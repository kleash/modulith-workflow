package com.modulith.workflow.workflows.w3.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.modulith.workflow.platform.audit.ManualActionAuditService;
import com.modulith.workflow.platform.error.OpsException;
import com.modulith.workflow.platform.security.UserContext;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.workflows.domain.AckOverride;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.ops.ManualAckRequest;
import com.modulith.workflow.workflows.ops.OpsActionResponse;
import com.modulith.workflow.workflows.repository.AckOverrideRepository;
import com.modulith.workflow.workflows.orchestration.Workflow3AckCoordinator;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class Workflow3AckOpsService {

    private static final String ACTION = "W3_ACK_INJECTED";

    private final TradeRecordRepository tradeRecordRepository;
    private final AckOverrideRepository ackOverrideRepository;
    private final Workflow3AckCoordinator ackCoordinator;
    private final ManualActionAuditService auditService;
    private final UserContext userContext;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Transactional
    public OpsActionResponse manualAck(ManualAckRequest request) {
        String target = normalizeTarget(request.target());
        TradeRecord record = tradeRecordRepository.findByMxCorrelationIdForUpdate(request.correlationId())
                .orElseThrow(() -> new OpsException("TRADE_NOT_FOUND", HttpStatus.NOT_FOUND,
                        "Trade not found for correlationId " + request.correlationId(),
                        List.of(request.correlationId())));
        FileReceipt receipt = record.getFileReceipt();
        if (receipt == null || !"workflow3".equalsIgnoreCase(receipt.getWorkflow())) {
            throw reject("WORKFLOW_MISMATCH", receipt, record, request.reason(),
                    "Trade not tied to workflow3", request.dryRun());
        }
        enforceAdminIfForce(request.force(), receipt, record, request.reason(), request.dryRun());
        validateState(receipt, record, request.force(), request.reason(), request.dryRun());
        List<String> steps = List.of(
                "validate trade and file status",
                "record ack override",
                "apply ack",
                "update counters and export"
        );
        if (request.dryRun()) {
            return response(receipt, request.dryRun(), "manual ack validation ok", steps,
                    Map.of("correlationId", request.correlationId(),
                            "tradeId", record.getTradeId(),
                            "target", target,
                            "statusBefore", record.getStatus().name()));
        }
        AckOverride existing = ackOverrideRepository.findByCorrelationIdAndTarget(request.correlationId(), target)
                .orElse(null);
        if (existing != null && !request.force()) {
            throw reject("ACK_OVERRIDE_EXISTS", receipt, record, request.reason(),
                    "Manual ack already applied for correlationId " + request.correlationId(), false);
        }
        AckOverride override = existing != null ? existing : new AckOverride();
        override.setCorrelationId(request.correlationId());
        override.setTarget(target);
        override.setPayloadJson(payloadJson(request, target));
        override.setAppliedBy(userContext.username());
        override.setFileReceipt(receipt);
        override.setTradeIds(record.getTradeId());
        override.setStatus(request.status());
        try {
            override = ackOverrideRepository.save(override);
        } catch (DataIntegrityViolationException e) {
            throw reject("ACK_OVERRIDE_EXISTS", receipt, record, request.reason(),
                    "Manual ack already applied for correlationId " + request.correlationId(), false);
        }
        TradeStatus beforeStatus = record.getStatus();
        try {
            ackCoordinator.handleAck(request.correlationId(), request.status(), request.message());
        } catch (Exception e) {
            auditFailure(receipt, record, request.reason(), "ack failed: " + e.getMessage());
            throw new OpsException("ACK_INJECT_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                    "Manual ack injection failed", List.of(e.getMessage()));
        }
        TradeRecord refreshed = tradeRecordRepository.findByTradeId(record.getTradeId()).orElse(record);
        auditSuccess(receipt, record, request.reason(),
                "status=" + beforeStatus, "status=" + refreshed.getStatus());
        return response(receipt, false, "manual ack applied", steps,
                Map.of("correlationId", request.correlationId(),
                        "tradeId", record.getTradeId(),
                        "target", target,
                        "overrideId", Optional.ofNullable(override.getId()).orElse(-1L),
                        "statusBefore", beforeStatus.name(),
                        "statusAfter", refreshed.getStatus().name()));
    }

    private void validateState(FileReceipt receipt,
                               TradeRecord record,
                               boolean force,
                               String reason,
                               boolean dryRun) {
        if (!force) {
            if (receipt.getStatus() == FileStatus.EXPORTED) {
                throw reject("INVALID_STATE", receipt, record, reason, "File already exported", dryRun);
            }
            List<FileStatus> allowed = List.of(
                    FileStatus.AWAITING_ACKS,
                    FileStatus.EXPORT_PENDING,
                    FileStatus.PARTIAL_EXPORTED
            );
            if (!allowed.contains(receipt.getStatus())) {
                throw reject("INVALID_STATE", receipt, record, reason,
                        "File not awaiting ACKs (" + receipt.getStatus() + ")", dryRun);
            }
            if (record.getStatus() != TradeStatus.SENT_MUREX && record.getStatus() != TradeStatus.MUREX_FAILED) {
                throw reject("INVALID_STATE", receipt, record, reason,
                        "Trade not awaiting ACK (" + record.getStatus() + ")", dryRun);
            }
        }
    }

    private void enforceAdminIfForce(boolean force,
                                     FileReceipt receipt,
                                     TradeRecord record,
                                     String reason,
                                     boolean dryRun) {
        if (force && !userContext.hasRole("OPS_ADMIN")) {
            if (!dryRun) {
                auditFailure(receipt, record, reason, "force requires OPS_ADMIN");
            }
            throw new OpsException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    "Force operation requires OPS_ADMIN", List.of());
        }
    }

    private OpsException reject(String errorCode,
                                FileReceipt receipt,
                                TradeRecord record,
                                String reason,
                                String message,
                                boolean dryRun) {
        if (!dryRun) {
            auditFailure(receipt, record, reason, message);
        }
        return new OpsException(errorCode, HttpStatus.BAD_REQUEST, message, List.of());
    }

    private OpsActionResponse response(FileReceipt receipt,
                                       boolean dryRun,
                                       String message,
                                       List<String> steps,
                                       Map<String, Object> details) {
        return new OpsActionResponse(receipt.getId(), receipt.getAttempt(), dryRun, ACTION, message, steps, details);
    }

    private String normalizeTarget(String target) {
        String normalized = target == null ? "" : target.trim().toUpperCase();
        if ("MX".equals(normalized)) {
            return "MUREX";
        }
        if (!"MUREX".equals(normalized)) {
            throw new OpsException("ACK_TARGET_UNSUPPORTED", HttpStatus.BAD_REQUEST,
                    "Unsupported target " + target, List.of());
        }
        return normalized;
    }

    private String payloadJson(ManualAckRequest request, String target) {
        try {
            JsonNode payload = request.payload();
            if (payload != null && !payload.isNull()) {
                return objectMapper.writeValueAsString(payload);
            }
            Map<String, Object> fallback = Map.of(
                    "correlationId", request.correlationId(),
                    "status", request.status(),
                    "message", Optional.ofNullable(request.message()).orElse(""),
                    "target", target
            );
            return objectMapper.writeValueAsString(fallback);
        } catch (Exception e) {
            return "{\"correlationId\":\"" + request.correlationId() + "\",\"status\":\"" + request.status() + "\"}";
        }
    }

    private void auditSuccess(FileReceipt receipt, TradeRecord record, String reason, String beforeRef, String afterRef) {
        auditService.record(ACTION, receipt.getId(), record.getId(), reason, userContext.username(),
                receipt.getCorrelationId(), true, beforeRef, afterRef, null, null);
    }

    private void auditFailure(FileReceipt receipt, TradeRecord record, String reason, String detail) {
        auditService.record(ACTION, receipt.getId(), record.getId(), reason, userContext.username(),
                receipt.getCorrelationId(), false, detail, null, null, null);
    }
}
