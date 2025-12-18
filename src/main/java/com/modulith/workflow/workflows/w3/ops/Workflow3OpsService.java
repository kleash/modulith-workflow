package com.modulith.workflow.workflows.w3.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.github.fge.jsonpatch.JsonPatch;
import com.github.fge.jsonpatch.JsonPatchException;
import com.modulith.workflow.platform.audit.ManualActionAuditService;
import com.modulith.workflow.platform.error.OpsException;
import com.modulith.workflow.platform.security.UserContext;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.ArtifactStoreIndex;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.domain.RepairPatch;
import com.modulith.workflow.workflows.ops.ApprovalRequest;
import com.modulith.workflow.workflows.ops.ArchiveSource;
import com.modulith.workflow.workflows.ops.OpsActionResponse;
import com.modulith.workflow.workflows.ops.RepairPatchType;
import com.modulith.workflow.workflows.ops.RetryArchiveRequest;
import com.modulith.workflow.workflows.ops.RetryExportRequest;
import com.modulith.workflow.workflows.ops.RetryParseRequest;
import com.modulith.workflow.workflows.ops.RetrySendTradesRequest;
import com.modulith.workflow.workflows.ops.RetryTypeRequestsRequest;
import com.modulith.workflow.workflows.orchestration.FileStorageStage;
import com.modulith.workflow.workflows.orchestration.Workflow3SendStage;
import com.modulith.workflow.workflows.repository.ArtifactStoreIndexRepository;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.repository.RepairPatchRepository;
import com.modulith.workflow.workflows.service.ArtifactService;
import com.modulith.workflow.workflows.service.Workflow3ExportStage;
import com.modulith.workflow.workflows.service.Workflow3Service;
import com.modulith.workflow.workflows.service.Workflow3TypeRequestService;
import com.modulith.workflow.workflows.service.WorkflowAttemptService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class Workflow3OpsService {

    private final FileReceiptRepository fileReceiptRepository;
    private final ArtifactStoreIndexRepository artifactStoreIndexRepository;
    private final ArtifactService artifactService;
    private final FileStorageStage fileStorageStage;
    private final Workflow3Service workflow3Service;
    private final Workflow3TypeRequestService typeRequestService;
    private final Workflow3SendStage workflow3SendStage;
    private final Workflow3ExportStage workflow3ExportStage;
    private final WorkflowAttemptService attemptService;
    private final WorkflowProperties workflowProperties;
    private final TradeRecordRepository tradeRecordRepository;
    private final TradeService tradeService;
    private final ManualActionAuditService auditService;
    private final UserContext userContext;
    private final StorageService storageService;
    private final RepairPatchRepository repairPatchRepository;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Transactional
    public OpsActionResponse retryArchive(Long fileId, RetryArchiveRequest request) {
        FileReceipt receipt = requireWorkflow(fileId);
        enforceAdminIfForce(request.force(), "W3_RETRY_ARCHIVE", receipt, request.reason(), request.dryRun());
        List<String> steps = new ArrayList<>();
        steps.add("validate source " + request.source());
        steps.add("create new attempt");
        steps.add("store archive");
        if (request.dryRun()) {
            validateArchiveSource(receipt, request.source(), true);
            return response(receipt, true, "W3_RETRY_ARCHIVE", "dry-run validation ok", steps);
        }
        validateArchiveSource(receipt, request.source(), false);
        Path sourcePath = resolveArchiveSource(receipt, request.source());
        attemptService.nextAttempt(receipt);
        fileStorageStage.store(receipt, sourcePath, "workflow3/archive");
        auditSuccess("W3_RETRY_ARCHIVE", receipt, request.reason(), "source=" + request.source(), receipt.getS3Key());
        return response(receipt, false, "W3_RETRY_ARCHIVE", "archive replayed", steps);
    }

    @Transactional
    public OpsActionResponse retryParse(Long fileId, RetryParseRequest request) {
        FileReceipt receipt = requireWorkflow(fileId);
        List<String> steps = List.of("validate parse eligibility", "create new attempt", "parse file");
        if (request.dryRun()) {
            validateParseState(receipt, true);
            resolveParseInput(receipt, request.replaceArtifactId(), true);
            return response(receipt, true, "W3_RETRY_PARSE", "dry-run validation ok", steps);
        }
        validateParseState(receipt, false);
        Path input = resolveParseInput(receipt, request.replaceArtifactId(), false);
        attemptService.nextAttempt(receipt);
        workflow3Service.parseAndPrepare(receipt.getId(), input.toString());
        auditSuccess("W3_RETRY_PARSE", receipt, request.reason(), "input=" + input.getFileName(), "status=" + receipt.getStatus());
        return response(receipt, false, "W3_RETRY_PARSE", "parse executed", steps);
    }

    @Transactional
    public OpsActionResponse retryTypeRequests(Long fileId, RetryTypeRequestsRequest request) {
        FileReceipt receipt = requireWorkflow(fileId);
        enforceAdminIfForce(request.force(), "W3_RESUBMIT_TYPE", receipt, request.reason(), request.dryRun());
        Set<String> typeCodes = resolveTypeCodes(fileId, request.typeCodes());
        List<String> steps = List.of("validate missing types", "create new attempt", "send SDW type requests");
        if (request.dryRun()) {
            if (typeCodes.isEmpty()) {
                throw reject("W3_RESUBMIT_TYPE", receipt, "No missing type codes found", List.of(), true);
            }
            return response(receipt, true, "W3_RESUBMIT_TYPE", "dry-run validation ok", steps);
        }
        if (typeCodes.isEmpty()) {
            throw reject("W3_RESUBMIT_TYPE", receipt, "No missing type codes found", List.of(), false);
        }
        attemptService.nextAttempt(receipt);
        typeRequestService.requestMissingTypes(typeCodes, receipt);
        auditSuccess("W3_RESUBMIT_TYPE", receipt, request.reason(), "typeCodes=" + typeCodes, "requested");
        return response(receipt, false, "W3_RESUBMIT_TYPE", "type requests re-submitted", steps);
    }

    @Transactional
    public OpsActionResponse retrySendTrades(Long fileId, RetrySendTradesRequest request) {
        FileReceipt receipt = requireWorkflow(fileId);
        enforceAdminIfForce(request.force(), "W3_RETRY_SEND", receipt, request.reason(), request.dryRun());
        List<String> steps = List.of("validate trade selection", "create new attempt", "send trades");
        List<TradeRecord> candidates = selectTrades(fileId, request.tradeIds());
        if (request.dryRun()) {
            if (candidates.isEmpty()) {
                throw reject("W3_RETRY_SEND", receipt, "No trades available to send", List.of(), true);
            }
            return response(receipt, true, "W3_RETRY_SEND", "dry-run validation ok", steps);
        }
        if (candidates.isEmpty()) {
            throw reject("W3_RETRY_SEND", receipt, "No trades available to send", List.of(), false);
        }
        attemptService.nextAttempt(receipt);
        if (request.force()) {
            resetFailedTrades(candidates);
        }
        workflow3SendStage.sendTrades(fileId, candidates);
        auditSuccess("W3_RETRY_SEND", receipt, request.reason(), "tradeCount=" + candidates.size(), "sent");
        return response(receipt, false, "W3_RETRY_SEND", "trades sent", steps);
    }

    @Transactional
    public OpsActionResponse retryExport(Long fileId, RetryExportRequest request) {
        FileReceipt receipt = requireWorkflow(fileId);
        enforceAdminIfForce(request.force(), "W3_RETRY_EXPORT", receipt, request.reason(), request.dryRun());
        List<String> steps = List.of("validate export eligibility", "create new attempt", "export acked trades");
        if (request.dryRun()) {
            validateExportState(receipt, true);
            return response(receipt, true, "W3_RETRY_EXPORT", "dry-run validation ok", steps);
        }
        validateExportState(receipt, false);
        attemptService.nextAttempt(receipt);
        workflow3ExportStage.tryExport(fileId);
        auditSuccess("W3_RETRY_EXPORT", receipt, request.reason(), "status=" + receipt.getStatus(), "exported");
        return response(receipt, false, "W3_RETRY_EXPORT", "export attempted", steps);
    }

    @Transactional
    public OpsActionResponse pause(Long fileId, Workflow3StateChangeRequest request) {
        return changeState(fileId, StateAction.PAUSE, request);
    }

    @Transactional
    public OpsActionResponse resume(Long fileId, Workflow3StateChangeRequest request) {
        return changeState(fileId, StateAction.RESUME, request);
    }

    @Transactional
    public OpsActionResponse reset(Long fileId, Workflow3StateChangeRequest request) {
        return changeState(fileId, StateAction.RESET, request);
    }

    @Transactional
    public OpsActionResponse ignore(Long fileId, Workflow3StateChangeRequest request) {
        return changeState(fileId, StateAction.IGNORE, request);
    }

    @Transactional
    public OpsActionResponse forceComplete(Long fileId, Workflow3StateChangeRequest request) {
        return changeState(fileId, StateAction.FORCE_COMPLETE, request);
    }

    public OpsActionResponse backfillWaitingAcks(BackfillWaitingAcksRequest request) {
        int limit = request.limit() == null ? 25 : request.limit();
        if (limit <= 0) {
            throw new OpsException("INVALID_REQUEST", HttpStatus.BAD_REQUEST,
                    "Limit must be positive", List.of(String.valueOf(limit)));
        }
        Instant cutoff = Instant.now().minusSeconds(request.olderThanMinutes() * 60L);
        List<FileStatus> statuses = List.of(FileStatus.AWAITING_ACKS, FileStatus.PARTIAL_EXPORTED);
        List<FileReceipt> candidates = fileReceiptRepository
                .findByWorkflowAndStatusInAndUpdatedAtBeforeOrderByUpdatedAtAsc("workflow3", statuses, cutoff)
                .stream()
                .filter(receipt -> !receipt.isPaused() && !receipt.isIgnored() && !receipt.isForceComplete())
                .limit(limit)
                .toList();
        List<Map<String, Object>> preview = candidates.stream()
                .map(receipt -> Map.<String, Object>of(
                        "fileId", receipt.getId(),
                        "status", receipt.getStatus().name(),
                        "updatedAt", receipt.getUpdatedAt()))
                .toList();
        List<String> steps = List.of("load candidates", "claim file receipts", "resend waiting trades", "trigger export");
        if (request.dryRun()) {
            return new OpsActionResponse(null, null, true, "W3_BACKFILL_ACKS",
                    "dry-run validation ok", steps, Map.of("candidates", preview));
        }
        List<Map<String, Object>> results = new ArrayList<>();
        for (FileReceipt candidate : candidates) {
            FileReceipt claimed = claimBackfillCandidate(candidate.getId(), cutoff, statuses);
            if (claimed == null) {
                continue;
            }
            try {
                List<TradeRecord> resend = tradeRecordRepository.findByFileReceipt_IdAndStatusIn(
                        claimed.getId(),
                        List.of(TradeStatus.SENT_MUREX, TradeStatus.MUREX_FAILED));
                if (!resend.isEmpty()) {
                    workflow3SendStage.sendTrades(claimed.getId(), resend);
                }
                workflow3ExportStage.tryExport(claimed.getId());
                auditService.record("W3_BACKFILL_ACKS", claimed.getId(), null, request.reason(), userContext.username(),
                        claimed.getCorrelationId(), true,
                        "status=" + claimed.getStatus() + ",resend=" + resend.size(),
                        "export attempted", null, null);
                results.add(Map.of(
                        "fileId", claimed.getId(),
                        "status", claimed.getStatus().name(),
                        "resendCount", resend.size()));
            } catch (Exception e) {
                auditService.record("W3_BACKFILL_ACKS", claimed.getId(), null, request.reason(), userContext.username(),
                        claimed.getCorrelationId(), false, "backfill failed", e.getMessage(), null, null);
                results.add(Map.of(
                        "fileId", claimed.getId(),
                        "status", claimed.getStatus().name(),
                        "error", e.getMessage()));
            }
        }
        return new OpsActionResponse(null, null, false, "W3_BACKFILL_ACKS",
                "backfill executed", steps, Map.of("results", results));
    }

    @Transactional
    public OpsActionResponse repairTrades(TradeRepairRequest request) {
        List<String> steps = List.of("validate patch", "apply trade updates", "record repair patch");
        ApprovalRequest approval = validateApproval(request.approval(), request.dryRun(), request.reason());
        List<TradeRecord> records = loadTradeRecords(request);
        List<TradeChange> changes;
        try {
            changes = buildTradeChanges(records, request);
        } catch (OpsException e) {
            if (!request.dryRun()) {
                auditTradeRepairFailure(request.reason(), e.getMessage(), approval);
            }
            throw e;
        }
        List<Map<String, String>> preview = toTradePreview(changes);
        if (request.dryRun()) {
            return repairTradeResponse(changes, true, "dry-run validation ok", steps, Map.of("trades", preview));
        }
        try {
            applyTradeChanges(changes, request, approval);
        } catch (OptimisticLockingFailureException e) {
            auditTradeRepairFailure(request.reason(), "Optimistic lock failure", approval);
            throw new OpsException("CONFLICT", HttpStatus.CONFLICT,
                    "Trade updated concurrently, retry repair", List.of());
        }
        return repairTradeResponse(changes, false, "trades repaired", steps, Map.of("trades", preview));
    }

    private void validateArchiveSource(FileReceipt receipt, ArchiveSource source, boolean dryRun) {
        if (source == ArchiveSource.INPUT) {
            Path inbound = Path.of(workflowProperties.getWorkflow3().getInboundPath(), receipt.getFileName());
            if (!Files.exists(inbound)) {
                throw reject("W3_RETRY_ARCHIVE", receipt, "Inbound file not found " + inbound, List.of(inbound.toString()), dryRun);
            }
        } else {
            boolean exists = artifactStoreIndexRepository.findTopByFileReceiptIdAndStageOrderByAttemptDesc(
                    receipt.getId(), ArtifactStage.ARCHIVE.name()).isPresent();
            if (!exists) {
                throw reject("W3_RETRY_ARCHIVE", receipt, "Archive artifact missing", List.of(), dryRun);
            }
        }
    }

    private void validateParseState(FileReceipt receipt, boolean dryRun) {
        if (FileStatus.EXPORTED.equals(receipt.getStatus())) {
            throw reject("W3_RETRY_PARSE", receipt, "Cannot parse after export", List.of(), dryRun);
        }
    }

    private void validateExportState(FileReceipt receipt, boolean dryRun) {
        if (FileStatus.EXPORTED.equals(receipt.getStatus())) {
            throw reject("W3_RETRY_EXPORT", receipt, "Already exported", List.of(), dryRun);
        }
    }

    private OpsActionResponse changeState(Long fileId, StateAction action, Workflow3StateChangeRequest request) {
        FileReceipt receipt = requireWorkflow(fileId);
        ApprovalRequest approval = validateApproval(request.approval(), request.dryRun(), request.reason());
        enforceAdminForState(action, receipt, request.reason(), request.dryRun());
        validateStateAction(action, receipt, request.dryRun(), request.reason());
        String beforeRef = stateRef(receipt);
        List<String> steps = List.of("load workflow instance", "validate state change", "apply state update");
        if (request.dryRun()) {
            return new OpsActionResponse(receipt.getId(), receipt.getAttempt(), true,
                    "W3_STATE_CHANGED", "dry-run validation ok", steps,
                    Map.of("action", action.name(), "before", beforeRef, "after", beforeRef));
        }
        try {
            applyStateChange(action, receipt, request.reason());
            fileReceiptRepository.save(receipt);
        } catch (OptimisticLockingFailureException e) {
            auditService.record("W3_STATE_CHANGED", receipt.getId(), null, request.reason(), userContext.username(),
                    receipt.getCorrelationId(), false, "optimistic lock failed", e.getMessage(),
                    approval != null ? approval.actor() : null,
                    approval != null ? approval.note() : null);
            throw new OpsException("CONFLICT", HttpStatus.CONFLICT,
                    "Workflow instance updated concurrently", List.of());
        }
        String afterRef = stateRef(receipt);
        auditService.record("W3_STATE_CHANGED", receipt.getId(), null, request.reason(), userContext.username(),
                receipt.getCorrelationId(), true, beforeRef, afterRef,
                approval != null ? approval.actor() : null,
                approval != null ? approval.note() : null);
        return new OpsActionResponse(receipt.getId(), receipt.getAttempt(), false,
                "W3_STATE_CHANGED", "state updated", steps,
                Map.of("action", action.name(), "before", beforeRef, "after", afterRef));
    }

    private void enforceAdminForState(StateAction action,
                                      FileReceipt receipt,
                                      String reason,
                                      boolean dryRun) {
        if ((action == StateAction.IGNORE || action == StateAction.FORCE_COMPLETE) && !userContext.hasRole("OPS_ADMIN")) {
            if (!dryRun) {
                auditService.record("W3_STATE_CHANGED", receipt.getId(), null, reason, userContext.username(),
                        receipt.getCorrelationId(), false, "admin required", action.name(), null, null);
            }
            throw new OpsException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    action.name() + " requires OPS_ADMIN", List.of());
        }
    }

    private void validateStateAction(StateAction action, FileReceipt receipt, boolean dryRun, String reason) {
        if ((action == StateAction.PAUSE || action == StateAction.RESUME)
                && (receipt.isIgnored() || receipt.isForceComplete())) {
            throw rejectStateChange(receipt, reason, "Cannot change pause state when ignored/force-complete", dryRun);
        }
        if (action == StateAction.PAUSE && receipt.isPaused()) {
            throw rejectStateChange(receipt, reason, "Already paused", dryRun);
        }
        if (action == StateAction.RESUME && !receipt.isPaused()) {
            throw rejectStateChange(receipt, reason, "Not paused", dryRun);
        }
        if (action == StateAction.IGNORE && receipt.isIgnored()) {
            throw rejectStateChange(receipt, reason, "Already ignored", dryRun);
        }
        if (action == StateAction.FORCE_COMPLETE && receipt.isForceComplete()) {
            throw rejectStateChange(receipt, reason, "Already force-completed", dryRun);
        }
    }

    private OpsException rejectStateChange(FileReceipt receipt, String reason, String message, boolean dryRun) {
        if (!dryRun) {
            auditService.record("W3_STATE_CHANGED", receipt.getId(), null, reason, userContext.username(),
                    receipt.getCorrelationId(), false, message, null, null, null);
        }
        return new OpsException("INVALID_STATE", HttpStatus.BAD_REQUEST, message, List.of());
    }

    private void applyStateChange(StateAction action, FileReceipt receipt, String reason) {
        switch (action) {
            case PAUSE -> receipt.setPaused(true);
            case RESUME -> receipt.setPaused(false);
            case RESET -> {
                receipt.setPaused(false);
                receipt.setIgnored(false);
                receipt.setForceComplete(false);
            }
            case IGNORE -> {
                receipt.setIgnored(true);
                receipt.setPaused(false);
                receipt.setLastError(reason);
            }
            case FORCE_COMPLETE -> {
                receipt.setForceComplete(true);
                receipt.setPaused(false);
                receipt.setIgnored(false);
                receipt.setStatus(FileStatus.EXPORTED);
                receipt.setExportedAt(Instant.now());
                receipt.setExportError(null);
                Integer processed = receipt.getRecordsProcessed();
                if (processed != null) {
                    receipt.setRecordsExported(processed);
                }
            }
        }
    }

    private String stateRef(FileReceipt receipt) {
        String value = "status=" + receipt.getStatus()
                + ",paused=" + receipt.isPaused()
                + ",ignored=" + receipt.isIgnored()
                + ",forceComplete=" + receipt.isForceComplete();
        return truncate(value, 240);
    }

    private FileReceipt claimBackfillCandidate(Long fileId, Instant cutoff, List<FileStatus> statuses) {
        return transactionTemplate.execute(status -> {
            FileReceipt receipt = fileReceiptRepository.findByIdForUpdate(fileId).orElse(null);
            if (receipt == null || !"workflow3".equalsIgnoreCase(receipt.getWorkflow())) {
                return null;
            }
            if (!statuses.contains(receipt.getStatus())) {
                return null;
            }
            if (receipt.isPaused() || receipt.isIgnored() || receipt.isForceComplete()) {
                return null;
            }
            Instant updatedAt = receipt.getUpdatedAt();
            if (updatedAt != null && updatedAt.isAfter(cutoff)) {
                return null;
            }
            receipt.setUpdatedAt(Instant.now());
            return fileReceiptRepository.save(receipt);
        });
    }

    private ApprovalRequest validateApproval(ApprovalRequest approval, boolean dryRun, String reason) {
        if (approval == null) {
            return null;
        }
        if (isBlank(approval.actor())) {
            throw rejectTradeRepair("Invalid approval actor", List.of(), dryRun, reason, approval);
        }
        return approval;
    }

    private List<TradeRecord> loadTradeRecords(TradeRepairRequest request) {
        List<String> tradeIds = request.tradeIds().stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(id -> !id.isEmpty())
                .distinct()
                .toList();
        if (tradeIds.isEmpty()) {
            throw new OpsException("INVALID_REQUEST", HttpStatus.BAD_REQUEST, "Trade IDs required", List.of());
        }
        List<TradeRecord> records = request.dryRun()
                ? tradeRecordRepository.findByTradeIdIn(tradeIds)
                : tradeRecordRepository.findByTradeIdInForUpdate(tradeIds);
        if (records.size() != tradeIds.size()) {
            List<String> found = records.stream().map(TradeRecord::getTradeId).toList();
            List<String> missing = tradeIds.stream().filter(id -> !found.contains(id)).toList();
            throw new OpsException("TRADE_NOT_FOUND", HttpStatus.NOT_FOUND,
                    "Trades not found", missing);
        }
        return records;
    }

    private List<TradeChange> buildTradeChanges(List<TradeRecord> records, TradeRepairRequest request) {
        if (request.patchType() != RepairPatchType.JSON_PATCH && request.patchType() != RepairPatchType.REPLACE) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST, "Unsupported patch type", List.of());
        }
        List<TradeChange> changes = new ArrayList<>();
        for (TradeRecord record : records) {
            validateTradeState(record);
            TradeUpdate updated = request.patchType() == RepairPatchType.JSON_PATCH
                    ? applyTradeJsonPatch(record, request.patch())
                    : applyTradeReplace(record, request.patch());
            changes.add(new TradeChange(record, updated,
                    formatTradeRef(record.getTradeId(), record.getTypeCode(), record.getStatus(), record.getStatusMessage()),
                    formatTradeRef(updated.tradeId(), updated.typeCode(), updated.status(), updated.statusMessage())));
        }
        return changes;
    }

    private void validateTradeState(TradeRecord record) {
        FileReceipt receipt = record.getFileReceipt();
        if (receipt == null || !"workflow3".equalsIgnoreCase(receipt.getWorkflow())) {
            throw new OpsException("WORKFLOW_MISMATCH", HttpStatus.BAD_REQUEST,
                    "Trade not tied to workflow3", List.of(record.getTradeId()));
        }
        if (FileStatus.EXPORTED.equals(receipt.getStatus())) {
            throw new OpsException("INVALID_STATE", HttpStatus.BAD_REQUEST,
                    "File already exported", List.of(receipt.getId().toString()));
        }
        if (record.getStatus() == TradeStatus.MUREX_ACKED || record.getStatus() == TradeStatus.EXPORTED) {
            throw new OpsException("INVALID_STATE", HttpStatus.BAD_REQUEST,
                    "Trade already finalized", List.of(record.getTradeId()));
        }
    }

    private TradeUpdate applyTradeJsonPatch(TradeRecord record, JsonNode patchNode) {
        if (patchNode == null || !patchNode.isArray()) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST, "JSON patch must be an array", List.of());
        }
        try {
            JsonPatch patch = JsonPatch.fromJson(patchNode);
            JsonNode current = objectMapper.valueToTree(Map.of(
                    "tradeId", record.getTradeId(),
                    "typeCode", record.getTypeCode(),
                    "status", record.getStatus().name(),
                    "statusMessage", Objects.toString(record.getStatusMessage(), ""),
                    "payload", payloadToNode(record.getPayload())
            ));
            JsonNode patched = patch.apply(current);
            String tradeId = asText(patched, "tradeId");
            String typeCode = asText(patched, "typeCode");
            String statusValue = asText(patched, "status");
            String statusMessage = asText(patched, "statusMessage");
            JsonNode payloadNode = patched.get("payload");
            if (!record.getTradeId().equals(tradeId)) {
                throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST,
                        "Trade ID cannot change", List.of(tradeId));
            }
            TradeStatus status = parseStatus(statusValue);
            if (isBlank(typeCode) || status == null) {
                throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST,
                        "Trade type and status are required", List.of(record.getTradeId()));
            }
            validateStatusTarget(status, record.getTradeId());
            return new TradeUpdate(tradeId, typeCode, status, statusMessage, serializePayload(payloadNode));
        } catch (JsonPatchException | IllegalArgumentException | java.io.IOException e) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST,
                    "Failed to apply JSON patch: " + e.getMessage(), List.of());
        }
    }

    private TradeUpdate applyTradeReplace(TradeRecord record, JsonNode patchNode) {
        if (patchNode == null || patchNode.isNull()) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST, "Patch payload required", List.of());
        }
        if (!patchNode.isObject()) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST, "Replace patch must be an object", List.of());
        }
        String tradeId = patchNode.hasNonNull("tradeId") ? patchNode.get("tradeId").asText() : record.getTradeId();
        if (!record.getTradeId().equals(tradeId)) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST,
                    "Trade ID cannot change", List.of(tradeId));
        }
        String typeCode = patchNode.hasNonNull("typeCode") ? patchNode.get("typeCode").asText() : record.getTypeCode();
        String statusMessage = patchNode.has("statusMessage") ? patchNode.get("statusMessage").asText() : record.getStatusMessage();
        TradeStatus status = record.getStatus();
        if (patchNode.hasNonNull("status")) {
            status = parseStatus(patchNode.get("status").asText());
        }
        if (isBlank(typeCode) || status == null) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST,
                    "Trade type and status are required", List.of(record.getTradeId()));
        }
        validateStatusTarget(status, record.getTradeId());
        JsonNode payloadNode = patchNode.get("payload");
        String payload = payloadNode != null ? serializePayload(payloadNode) : record.getPayload();
        return new TradeUpdate(record.getTradeId(), typeCode, status, statusMessage, payload);
    }

    private void validateStatusTarget(TradeStatus status, String tradeId) {
        if (status == TradeStatus.MUREX_ACKED || status == TradeStatus.EXPORTED) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST,
                    "Trade status cannot be set to final state", List.of(tradeId));
        }
    }

    private TradeStatus parseStatus(String value) {
        if (value == null) {
            return null;
        }
        try {
            return TradeStatus.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST,
                    "Unknown trade status " + value, List.of(value));
        }
    }

    private JsonNode payloadToNode(String payload) {
        if (payload == null) {
            return NullNode.getInstance();
        }
        try {
            return objectMapper.readTree(payload);
        } catch (Exception e) {
            return TextNode.valueOf(payload);
        }
    }

    private String serializePayload(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            return node.asText();
        }
        try {
            return objectMapper.writeValueAsString(node);
        } catch (Exception e) {
            return node.toString();
        }
    }

    private void applyTradeChanges(List<TradeChange> changes,
                                   TradeRepairRequest request,
                                   ApprovalRequest approval) {
        for (TradeChange change : changes) {
            TradeRecord record = change.record();
            TradeUpdate update = change.updated();
            record.setTypeCode(update.typeCode());
            record.setPayload(update.payload());
            record.setStatus(update.status());
            record.setStatusMessage(update.statusMessage());
            if (update.status() == TradeStatus.MUREX_FAILED) {
                record.setLastError(update.statusMessage());
            } else {
                record.setLastError(null);
            }
            tradeRecordRepository.save(record);

            repairPatchRepository.save(RepairPatch.builder()
                    .scope("TRADE")
                    .targetId(record.getTradeId())
                    .patchType(request.patchType().name())
                    .patchBody(serializePatch(request.patch()))
                    .appliedBy(userContext.username())
                    .approvedBy(approval != null ? approval.actor() : null)
                    .dryRun(false)
                    .beforeRef(change.beforeRef())
                    .afterRef(change.afterRef())
                    .build());

            auditTradeRepairSuccess(record, request.reason(), change.beforeRef(), change.afterRef(), approval);
        }
    }

    private String serializePatch(JsonNode patch) {
        try {
            return objectMapper.writeValueAsString(patch);
        } catch (Exception e) {
            return patch != null ? patch.toString() : "";
        }
    }

    private OpsActionResponse repairTradeResponse(List<TradeChange> changes,
                                                  boolean dryRun,
                                                  String message,
                                                  List<String> steps,
                                                  Map<String, Object> details) {
        Long fileId = resolveSingleFileId(changes);
        Integer attempt = null;
        if (fileId != null) {
            attempt = changes.stream()
                    .map(TradeChange::record)
                    .map(TradeRecord::getFileReceipt)
                    .filter(Objects::nonNull)
                    .map(FileReceipt::getAttempt)
                    .findFirst()
                    .orElse(null);
        }
        return new OpsActionResponse(fileId, attempt, dryRun, "W3_REPAIR_TRADE", message, steps, details);
    }

    private Long resolveSingleFileId(List<TradeChange> changes) {
        Set<Long> fileIds = changes.stream()
                .map(TradeChange::record)
                .map(TradeRecord::getFileReceipt)
                .filter(Objects::nonNull)
                .map(FileReceipt::getId)
                .distinct()
                .collect(Collectors.toSet());
        if (fileIds.size() == 1) {
            return fileIds.iterator().next();
        }
        return null;
    }

    private List<Map<String, String>> toTradePreview(List<TradeChange> changes) {
        List<Map<String, String>> preview = new ArrayList<>();
        for (TradeChange change : changes) {
            Map<String, String> item = new LinkedHashMap<>();
            item.put("tradeId", change.record().getTradeId());
            item.put("before", change.beforeRef());
            item.put("after", change.afterRef());
            preview.add(item);
        }
        return preview;
    }

    private String formatTradeRef(String tradeId, String typeCode, TradeStatus status, String message) {
        String value = String.format("tradeId=%s,type=%s,status=%s,message=%s",
                tradeId, typeCode, status != null ? status.name() : "null", Objects.toString(message, ""));
        return truncate(value, 240);
    }

    private String truncate(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }

    private String asText(JsonNode node, String field) {
        return node != null && node.hasNonNull(field) ? node.get(field).asText() : null;
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private OpsException rejectTradeRepair(String message,
                                           List<String> details,
                                           boolean dryRun,
                                           String reason,
                                           ApprovalRequest approval) {
        if (!dryRun) {
            auditTradeRepairFailure(reason, message, approval);
        }
        return new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST, message, details);
    }

    private void auditTradeRepairSuccess(TradeRecord record,
                                         String reason,
                                         String beforeRef,
                                         String afterRef,
                                         ApprovalRequest approval) {
        FileReceipt receipt = record.getFileReceipt();
        auditService.record("W3_REPAIR_TRADE",
                receipt != null ? receipt.getId() : null,
                record.getId(),
                reason,
                userContext.username(),
                receipt != null ? receipt.getCorrelationId() : null,
                true,
                beforeRef,
                afterRef,
                approval != null ? approval.actor() : null,
                approval != null ? approval.note() : null);
    }

    private void auditTradeRepairFailure(String reason, String detail, ApprovalRequest approval) {
        auditService.record("W3_REPAIR_TRADE", null, null, reason, userContext.username(),
                null, false, detail, null,
                approval != null ? approval.actor() : null,
                approval != null ? approval.note() : null);
    }

    private Path resolveArchiveSource(FileReceipt receipt, ArchiveSource source) {
        if (source == ArchiveSource.INPUT) {
            return Path.of(workflowProperties.getWorkflow3().getInboundPath(), receipt.getFileName());
        }
        return artifactService.materializeArtifact(receipt.getId(), ArtifactStage.ARCHIVE, null, "w3-archive");
    }

    private Path resolveParseInput(FileReceipt receipt, Long replaceArtifactId, boolean dryRun) {
        if (replaceArtifactId == null) {
            if (dryRun) {
                boolean exists = artifactStoreIndexRepository.findTopByFileReceiptIdAndStageOrderByAttemptDesc(
                        receipt.getId(), ArtifactStage.ARCHIVE.name()).isPresent();
                if (!exists) {
                    throw reject("W3_RETRY_PARSE", receipt, "Archive artifact missing", List.of(), true);
                }
                return null;
            }
            return artifactService.materializeArtifact(receipt.getId(), ArtifactStage.ARCHIVE, null, "w3-archive");
        }
        ArtifactStoreIndex artifact = artifactStoreIndexRepository.findById(replaceArtifactId)
                .orElseThrow(() -> new OpsException("ARTIFACT_NOT_FOUND", HttpStatus.NOT_FOUND,
                        "Replace artifact not found", List.of(String.valueOf(replaceArtifactId))));
        if (!receipt.getId().equals(artifact.getFileReceipt().getId())) {
            throw new OpsException("ARTIFACT_MISMATCH", HttpStatus.BAD_REQUEST,
                    "Replace artifact does not belong to file " + receipt.getId(), List.of(String.valueOf(replaceArtifactId)));
        }
        if (dryRun) {
            return null;
        }
        return materializeArtifact(artifact, "w3-replace");
    }

    private Set<String> resolveTypeCodes(Long fileId, Set<String> requested) {
        if (requested != null && !requested.isEmpty()) {
            return requested;
        }
        return tradeRecordRepository.findByFileReceipt_Id(fileId).stream()
                .filter(record -> record.getStatus() == TradeStatus.TYPE_PENDING
                        || record.getStatus() == TradeStatus.TYPE_REQUESTED
                        || record.getStatus() == TradeStatus.MUREX_FAILED)
                .map(TradeRecord::getTypeCode)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    private List<TradeRecord> selectTrades(Long fileId, List<String> tradeIds) {
        List<TradeRecord> records = tradeRecordRepository.findByFileReceipt_Id(fileId);
        if (tradeIds == null || tradeIds.isEmpty()) {
            return records.stream()
                    .filter(record -> record.getStatus() == TradeStatus.TYPE_READY
                            || record.getStatus() == TradeStatus.MUREX_FAILED)
                    .collect(Collectors.toList());
        }
        return records.stream()
                .filter(record -> tradeIds.contains(record.getTradeId()))
                .collect(Collectors.toList());
    }

    private void resetFailedTrades(List<TradeRecord> trades) {
        trades.stream()
                .filter(record -> record.getStatus() == TradeStatus.MUREX_FAILED)
                .forEach(record -> {
                    record.setStatus(TradeStatus.TYPE_READY);
                    record.setLastError(null);
                });
    }

    private Path materializeArtifact(ArtifactStoreIndex artifact, String prefix) {
        try {
            byte[] data = storageService.read(artifact.getLocation());
            Path tmp = Files.createTempFile(prefix, "-" + artifact.getId());
            Files.write(tmp, data);
            return tmp;
        } catch (Exception e) {
            throw new OpsException("ARTIFACT_READ_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                    "Failed to read artifact " + artifact.getId(), List.of(e.getMessage()));
        }
    }

    private FileReceipt requireWorkflow(Long fileId) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new OpsException("FILE_NOT_FOUND", HttpStatus.NOT_FOUND,
                        "File receipt not found " + fileId, List.of(String.valueOf(fileId))));
        if (!"workflow3".equalsIgnoreCase(receipt.getWorkflow())) {
            throw new OpsException("WORKFLOW_MISMATCH", HttpStatus.BAD_REQUEST,
                    "File " + fileId + " is not part of workflow3", List.of());
        }
        return receipt;
    }

    private OpsActionResponse response(FileReceipt receipt, boolean dryRun, String action, String message, List<String> steps) {
        return new OpsActionResponse(receipt.getId(), receipt.getAttempt(), dryRun, action, message, steps, null);
    }

    private void enforceAdminIfForce(boolean force, String action, FileReceipt receipt, String reason, boolean dryRun) {
        if (force && !userContext.hasRole("OPS_ADMIN")) {
            if (!dryRun) {
                auditFailure(action, receipt, reason, "force requires OPS_ADMIN");
            }
            throw new OpsException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    "Force operation requires OPS_ADMIN", List.of());
        }
    }

    private OpsException reject(String action, FileReceipt receipt, String message, List<String> details, boolean dryRun) {
        if (!dryRun) {
            auditFailure(action, receipt, "validation", message);
        }
        return new OpsException("INVALID_STATE", HttpStatus.BAD_REQUEST, message, details);
    }

    private void auditSuccess(String action, FileReceipt receipt, String reason, String beforeRef, String afterRef) {
        auditService.record(action, receipt.getId(), null, reason, userContext.username(),
                receipt.getCorrelationId(), true, beforeRef, afterRef, null, null);
    }

    private void auditFailure(String action, FileReceipt receipt, String reason, String detail) {
        auditService.record(action, receipt.getId(), null, reason, userContext.username(),
                receipt.getCorrelationId(), false, detail, null, null, null);
    }

    private record TradeUpdate(String tradeId,
                               String typeCode,
                               TradeStatus status,
                               String statusMessage,
                               String payload) {
    }

    private record TradeChange(TradeRecord record,
                               TradeUpdate updated,
                               String beforeRef,
                               String afterRef) {
    }

    private enum StateAction {
        PAUSE,
        RESUME,
        RESET,
        IGNORE,
        FORCE_COMPLETE
    }
}
