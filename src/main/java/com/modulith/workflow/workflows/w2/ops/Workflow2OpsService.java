package com.modulith.workflow.workflows.w2.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.fge.jsonpatch.JsonPatch;
import com.github.fge.jsonpatch.JsonPatchException;
import com.modulith.workflow.platform.audit.ManualActionAuditService;
import com.modulith.workflow.platform.error.OpsException;
import com.modulith.workflow.platform.security.UserContext;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.domain.TradeType;
import com.modulith.workflow.trade.repository.TradeTypeRepository;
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
import com.modulith.workflow.workflows.ops.RetryParseRequest;
import com.modulith.workflow.workflows.orchestration.FileStorageStage;
import com.modulith.workflow.workflows.repository.ArtifactStoreIndexRepository;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.repository.RepairPatchRepository;
import com.modulith.workflow.workflows.service.ArtifactService;
import com.modulith.workflow.workflows.service.Workflow2Service;
import com.modulith.workflow.workflows.service.WorkflowAttemptService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class Workflow2OpsService {

    private final FileReceiptRepository fileReceiptRepository;
    private final ArtifactStoreIndexRepository artifactStoreIndexRepository;
    private final ArtifactService artifactService;
    private final FileStorageStage fileStorageStage;
    private final Workflow2Service workflow2Service;
    private final WorkflowAttemptService attemptService;
    private final WorkflowProperties workflowProperties;
    private final ManualActionAuditService auditService;
    private final UserContext userContext;
    private final StorageService storageService;
    private final TradeTypeRepository tradeTypeRepository;
    private final RepairPatchRepository repairPatchRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Transactional
    public OpsActionResponse retryArchive(Long fileId, RetryArchiveRequest request) {
        FileReceipt receipt = requireWorkflow(fileId);
        List<String> steps = new ArrayList<>();
        steps.add("validate source " + request.source());
        steps.add("create new attempt");
        steps.add("store archive");
        if (request.dryRun()) {
            validateArchiveSource(receipt, request.source(), true);
            return response(receipt, true, "W2_RETRY_ARCHIVE", "dry-run validation ok", steps);
        }
        validateArchiveSource(receipt, request.source(), false);
        Path sourcePath = resolveArchiveSource(receipt, request.source());
        attemptService.nextAttempt(receipt);
        fileStorageStage.store(receipt, sourcePath, "workflow2/archive");
        auditSuccess("W2_RETRY_ARCHIVE", receipt, request.reason(), "source=" + request.source(), receipt.getS3Key());
        return response(receipt, false, "W2_RETRY_ARCHIVE", "archive replayed", steps);
    }

    @Transactional
    public OpsActionResponse retryParse(Long fileId, RetryParseRequest request) {
        FileReceipt receipt = requireWorkflow(fileId);
        List<String> steps = List.of("validate parse eligibility", "create new attempt", "parse file");
        if (request.dryRun()) {
            validateParseState(receipt, true);
            resolveParseInput(receipt, request.replaceArtifactId(), true);
            return response(receipt, true, "W2_RETRY_PARSE", "dry-run validation ok", steps);
        }
        validateParseState(receipt, false);
        Path input = resolveParseInput(receipt, request.replaceArtifactId(), false);
        attemptService.nextAttempt(receipt);
        workflow2Service.parseAndUpsert(receipt.getId(), input.toString());
        auditSuccess("W2_RETRY_PARSE", receipt, request.reason(), "input=" + input.getFileName(), "status=" + receipt.getStatus());
        return response(receipt, false, "W2_RETRY_PARSE", "parse executed", steps);
    }

    @Transactional
    public OpsActionResponse repairTradeTypes(TradeTypeRepairRequest request) {
        List<String> steps = List.of("validate patch", "apply trade type updates", "record repair patch");
        ApprovalRequest approval = validateApproval(request.approval(), request.dryRun(), request.reason());
        List<TradeTypeChange> changes;
        try {
            changes = buildTradeTypeChanges(request);
        } catch (OpsException e) {
            if (!request.dryRun()) {
                auditRepairFailure(request.reason(), e.getMessage(), approval);
            }
            throw e;
        }
        List<Map<String, String>> preview = toPreview(changes);
        if (request.dryRun()) {
            return repairResponse(true, "dry-run validation ok", steps, Map.of("tradeTypes", preview));
        }
        try {
            applyTradeTypeChanges(changes, request, approval);
        } catch (OptimisticLockingFailureException e) {
            auditRepairFailure(request.reason(), "Optimistic lock failure", approval);
            throw new OpsException("CONFLICT", HttpStatus.CONFLICT,
                    "Trade type updated concurrently, retry repair", List.of());
        }
        return repairResponse(false, "trade types repaired", steps, Map.of("tradeTypes", preview));
    }

    private void validateArchiveSource(FileReceipt receipt, ArchiveSource source, boolean dryRun) {
        if (source == ArchiveSource.INPUT) {
            Path inbound = Path.of(workflowProperties.getWorkflow2().getInboundPath(), receipt.getFileName());
            if (!Files.exists(inbound)) {
                throw reject("W2_RETRY_ARCHIVE", receipt, "Inbound file not found " + inbound, List.of(inbound.toString()), dryRun);
            }
        } else {
            boolean exists = artifactStoreIndexRepository.findTopByFileReceiptIdAndStageOrderByAttemptDesc(
                    receipt.getId(), ArtifactStage.ARCHIVE.name()).isPresent();
            if (!exists) {
                throw reject("W2_RETRY_ARCHIVE", receipt, "Archive artifact missing", List.of(), dryRun);
            }
        }
    }

    private void validateParseState(FileReceipt receipt, boolean dryRun) {
        if (FileStatus.SENT.equals(receipt.getStatus())) {
            throw reject("W2_RETRY_PARSE", receipt, "Cannot parse after send", List.of(), dryRun);
        }
    }

    private ApprovalRequest validateApproval(ApprovalRequest approval, boolean dryRun, String reason) {
        if (approval == null) {
            return null;
        }
        if (isBlank(approval.actor())) {
            throw rejectRepair("Invalid approval actor", List.of(), dryRun, reason, approval);
        }
        return approval;
    }

    private List<TradeTypeChange> buildTradeTypeChanges(TradeTypeRepairRequest request) {
        if (request.patchType() == RepairPatchType.JSON_PATCH) {
            String target = normalizeCode(request.targetCode());
            if (target == null) {
                throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST,
                        "targetCode required for JSON patch", List.of());
            }
            TradeType existing = tradeTypeRepository.findByCode(target)
                    .orElseThrow(() -> new OpsException("TRADE_TYPE_NOT_FOUND", HttpStatus.NOT_FOUND,
                            "Trade type not found " + target, List.of(target)));
            TradeTypeUpdate updated = applyTradeTypePatch(existing, request.patch());
            return List.of(new TradeTypeChange(target, existing, updated,
                    formatTradeTypeRef(existing), formatTradeTypeRef(updated)));
        }
        if (request.patchType() != RepairPatchType.REPLACE) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST, "Unsupported patch type", List.of());
        }
        List<TradeTypeUpdate> updates = parseTradeTypeReplacements(request.patch());
        List<TradeTypeChange> changes = new ArrayList<>();
        for (TradeTypeUpdate update : updates) {
            TradeType existing = tradeTypeRepository.findByCode(update.code()).orElse(null);
            changes.add(new TradeTypeChange(update.code(), existing, update,
                    formatTradeTypeRef(existing), formatTradeTypeRef(update)));
        }
        return changes;
    }

    private TradeTypeUpdate applyTradeTypePatch(TradeType existing, JsonNode patchNode) {
        if (patchNode == null || !patchNode.isArray()) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST, "JSON patch must be an array", List.of());
        }
        try {
            JsonPatch patch = JsonPatch.fromJson(patchNode);
            JsonNode current = objectMapper.valueToTree(Map.of(
                    "code", existing.getCode(),
                    "description", existing.getDescription(),
                    "source", Objects.toString(existing.getSource(), "")
            ));
            JsonNode patched = patch.apply(current);
            String code = asText(patched, "code");
            String description = asText(patched, "description");
            String source = asText(patched, "source");
            if (!existing.getCode().equals(code)) {
                throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST,
                        "Trade type code cannot change", List.of(code));
            }
            if (isBlank(description)) {
                throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST,
                        "Trade type description is required", List.of(code));
            }
            return new TradeTypeUpdate(code, description, sanitizeSource(source, existing.getSource()));
        } catch (JsonPatchException | IllegalArgumentException | java.io.IOException e) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST,
                    "Failed to apply JSON patch: " + e.getMessage(), List.of());
        }
    }

    private List<TradeTypeUpdate> parseTradeTypeReplacements(JsonNode patchNode) {
        if (patchNode == null || patchNode.isNull()) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST, "Patch payload required", List.of());
        }
        List<JsonNode> nodes = new ArrayList<>();
        if (patchNode.isArray()) {
            patchNode.forEach(nodes::add);
        } else {
            nodes.add(patchNode);
        }
        if (nodes.isEmpty()) {
            throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST, "Patch payload empty", List.of());
        }
        Set<String> seen = new java.util.HashSet<>();
        List<TradeTypeUpdate> updates = new ArrayList<>();
        for (JsonNode node : nodes) {
            String code = textValue(node, "code");
            String description = textValue(node, "description");
            String source = node.hasNonNull("source") ? node.get("source").asText() : "OPS";
            if (isBlank(code) || isBlank(description)) {
                throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST,
                        "Trade type code and description are required", List.of());
            }
            if (!seen.add(code)) {
                throw new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST,
                        "Duplicate trade type code " + code, List.of(code));
            }
            updates.add(new TradeTypeUpdate(code, description, sanitizeSource(source, null)));
        }
        return updates;
    }

    private void applyTradeTypeChanges(List<TradeTypeChange> changes,
                                       TradeTypeRepairRequest request,
                                       ApprovalRequest approval) {
        for (TradeTypeChange change : changes) {
            TradeType entity = change.existing() != null ? change.existing() : new TradeType();
            entity.setCode(change.updated().code());
            entity.setDescription(change.updated().description());
            entity.setSource(change.updated().source());
            entity.setReceivedAt(Instant.now());
            tradeTypeRepository.save(entity);

            repairPatchRepository.save(RepairPatch.builder()
                    .scope("TRADE_TYPE")
                    .targetId(change.code())
                    .patchType(request.patchType().name())
                    .patchBody(serializePatch(request.patch()))
                    .appliedBy(userContext.username())
                    .approvedBy(approval != null ? approval.actor() : null)
                    .dryRun(false)
                    .beforeRef(change.beforeRef())
                    .afterRef(change.afterRef())
                    .build());

            auditRepairSuccess(request.reason(), change.beforeRef(), change.afterRef(), change.code(), approval);
        }
    }

    private String serializePatch(JsonNode patch) {
        try {
            return objectMapper.writeValueAsString(patch);
        } catch (Exception e) {
            return patch != null ? patch.toString() : "";
        }
    }

    private OpsActionResponse repairResponse(boolean dryRun,
                                             String message,
                                             List<String> steps,
                                             Map<String, Object> details) {
        return new OpsActionResponse(null, null, dryRun, "W2_REPAIR_TYPE", message, steps, details);
    }

    private List<Map<String, String>> toPreview(List<TradeTypeChange> changes) {
        List<Map<String, String>> preview = new ArrayList<>();
        for (TradeTypeChange change : changes) {
            Map<String, String> item = new LinkedHashMap<>();
            item.put("code", change.code());
            item.put("before", change.beforeRef());
            item.put("after", change.afterRef());
            preview.add(item);
        }
        return preview;
    }

    private String formatTradeTypeRef(TradeType type) {
        if (type == null) {
            return "missing";
        }
        return formatTradeTypeRef(type.getCode(), type.getDescription(), type.getSource());
    }

    private String formatTradeTypeRef(TradeTypeUpdate update) {
        return formatTradeTypeRef(update.code(), update.description(), update.source());
    }

    private String formatTradeTypeRef(String code, String description, String source) {
        return truncate(String.format("code=%s,desc=%s,source=%s", code, description, source), 240);
    }

    private String truncate(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max);
    }

    private String sanitizeSource(String source, String fallback) {
        if (!isBlank(source)) {
            return source;
        }
        return isBlank(fallback) ? "OPS" : fallback;
    }

    private String normalizeCode(String value) {
        if (isBlank(value)) {
            return null;
        }
        return value.trim();
    }

    private String asText(JsonNode node, String field) {
        return node != null && node.hasNonNull(field) ? node.get(field).asText() : null;
    }

    private String textValue(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        return node.get(field).asText();
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private OpsException rejectRepair(String message,
                                      List<String> details,
                                      boolean dryRun,
                                      String reason,
                                      ApprovalRequest approval) {
        if (!dryRun) {
            auditRepairFailure(reason, message, approval);
        }
        return new OpsException("INVALID_PATCH", HttpStatus.BAD_REQUEST, message, details);
    }

    private void auditRepairSuccess(String reason,
                                    String beforeRef,
                                    String afterRef,
                                    String targetCode,
                                    ApprovalRequest approval) {
        auditService.record("W2_REPAIR_TYPE", null, null, reason, userContext.username(),
                targetCode, true, beforeRef, afterRef,
                approval != null ? approval.actor() : null,
                approval != null ? approval.note() : null);
    }

    private void auditRepairFailure(String reason, String detail, ApprovalRequest approval) {
        auditService.record("W2_REPAIR_TYPE", null, null, reason, userContext.username(),
                null, false, detail, null,
                approval != null ? approval.actor() : null,
                approval != null ? approval.note() : null);
    }

    private record TradeTypeUpdate(String code, String description, String source) {
    }

    private record TradeTypeChange(String code,
                                   TradeType existing,
                                   TradeTypeUpdate updated,
                                   String beforeRef,
                                   String afterRef) {
    }

    private Path resolveArchiveSource(FileReceipt receipt, ArchiveSource source) {
        if (source == ArchiveSource.INPUT) {
            return Path.of(workflowProperties.getWorkflow2().getInboundPath(), receipt.getFileName());
        }
        return artifactService.materializeArtifact(receipt.getId(), ArtifactStage.ARCHIVE, null, "w2-archive");
    }

    private Path resolveParseInput(FileReceipt receipt, Long replaceArtifactId, boolean dryRun) {
        if (replaceArtifactId == null) {
            if (dryRun) {
                boolean exists = artifactStoreIndexRepository.findTopByFileReceiptIdAndStageOrderByAttemptDesc(
                        receipt.getId(), ArtifactStage.ARCHIVE.name()).isPresent();
                if (!exists) {
                    throw reject("W2_RETRY_PARSE", receipt, "Archive artifact missing", List.of(), true);
                }
                return null;
            }
            return artifactService.materializeArtifact(receipt.getId(), ArtifactStage.ARCHIVE, null, "w2-archive");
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
        return materializeArtifact(artifact, "w2-replace");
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
        if (!"workflow2".equalsIgnoreCase(receipt.getWorkflow())) {
            throw new OpsException("WORKFLOW_MISMATCH", HttpStatus.BAD_REQUEST,
                    "File " + fileId + " is not part of workflow2", List.of());
        }
        return receipt;
    }

    private OpsActionResponse response(FileReceipt receipt, boolean dryRun, String action, String message, List<String> steps) {
        return new OpsActionResponse(receipt.getId(), receipt.getAttempt(), dryRun, action, message, steps, null);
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
}
