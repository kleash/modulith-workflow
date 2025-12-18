package com.modulith.workflow.workflows.orchestration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.ArtifactService;
import com.modulith.workflow.workflows.service.Workflow3ExportStage;
import com.modulith.workflow.workflows.service.Workflow3TypeRequestService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class Workflow3AckCoordinator {

    private static final Logger log = LoggerFactory.getLogger(Workflow3AckCoordinator.class);
    private final TradeService tradeService;
    private final TradeRecordRepository tradeRecordRepository;
    private final FileReceiptRepository fileReceiptRepository;
    private final Workflow3ExportStage exportStage;
    private final Workflow3TypeRequestService typeRequestService;
    private final AlertService alertService;
    private final WorkflowProperties properties;
    private final ArtifactService artifactService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Transactional
    public void handleAck(String correlationId, String status, String message) {
        TradeService.AckResult result = tradeService.handleAck(correlationId, status, message);
        TradeRecord record = result.record();
        if (record == null || record.getFileReceipt() == null) {
            log.warn("Ack received for unknown correlation {}", correlationId);
            return;
        }
        if (!result.applied()) {
            log.info("Duplicate ack ignored for correlation {}", correlationId);
            return;
        }
        Long fileId = record.getFileReceipt().getId();
        FileReceipt receipt = record.getFileReceipt();
        if (!"ACK".equalsIgnoreCase(status) && !"OK".equalsIgnoreCase(status)) {
            alertService.createAlert(
                    "WORKFLOW3_ACK_FAILED",
                    AlertSeverity.CRITICAL,
                    "Murex returned failure for " + record.getTradeId(),
                    receipt.getCorrelationId(),
                    "workflow3");
        }
        updateFileCounters(fileId);
        storeAckSnapshot(receipt);
        if (!shouldSkipAutoProcessing(receipt)) {
            exportStage.tryExport(fileId);
        }
    }

    @Scheduled(fixedDelayString = "PT15S")
    public void scanPendingAcks() {
        fileReceiptRepository.findAll().stream()
                .filter(receipt -> receipt.getStatus() == FileStatus.AWAITING_ACKS
                        || receipt.getStatus() == FileStatus.PARTIAL_EXPORTED
                        || receipt.getStatus() == FileStatus.EXPORT_PENDING)
                .filter(receipt -> !shouldSkipAutoProcessing(receipt))
                .forEach(receipt -> {
                    checkTimeout(receipt);
                    updateFileCounters(receipt.getId());
                    exportStage.tryExport(receipt.getId());
                });
        typeRequestService.timeoutPendingRequests();
    }

    private void updateFileCounters(Long fileId) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId).orElse(null);
        if (receipt == null) {
            return;
        }
        int expected = Optional.ofNullable(receipt.getRecordsProcessed()).orElse(0);
        List<TradeStatus> ackedStatuses = List.of(TradeStatus.MUREX_ACKED, TradeStatus.EXPORTED);
        long acked = tradeRecordRepository.countByFileReceipt_IdAndStatusIn(fileId, ackedStatuses);
        receipt.setRecordsAcked((int) acked);
        if (expected > 0 && acked >= expected && receipt.getRecordsExported() < expected) {
            receipt.setStatus(FileStatus.EXPORT_PENDING);
        }
        fileReceiptRepository.save(receipt);
    }

    private void checkTimeout(FileReceipt receipt) {
        int timeoutSeconds = Optional.ofNullable(properties.getWorkflow3().getAckTimeoutSeconds()).orElse(20);
        if (timeoutSeconds <= 0) {
            return;
        }
        Instant cutoff = Instant.now().minusSeconds(timeoutSeconds);
        var records = tradeRecordRepository.findByFileReceipt_Id(receipt.getId());
        Instant oldestSend = records.stream()
                .map(TradeRecord::getSentAt)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElse(receipt.getReceivedAt());
        if (oldestSend != null && oldestSend.isBefore(cutoff)
                && (FileStatus.AWAITING_ACKS.equals(receipt.getStatus()) || FileStatus.EXPORT_PENDING.equals(receipt.getStatus()))) {
            records.stream()
                    .filter(r -> r.getStatus() == TradeStatus.SENT_MUREX)
                    .forEach(r -> tradeService.markFailed(r.getTradeId(), "Ack timeout"));
            receipt.setError("Ack timeout after " + timeoutSeconds + "s");
            receipt.setLastError(receipt.getError());
            receipt.setStatus(FileStatus.PARTIAL_EXPORTED);
            fileReceiptRepository.save(receipt);
            alertService.createAlert(
                    "WORKFLOW3_ACK_TIMEOUT",
                    AlertSeverity.WARNING,
                    "Timed out waiting for MX acks for file " + receipt.getFileName(),
                    receipt.getCorrelationId(),
                    "workflow3");
            log.warn("Ack timeout for workflow3 file {} after {}s", receipt.getId(), timeoutSeconds);
        }
    }

    private void storeAckSnapshot(FileReceipt receipt) {
        try {
            List<TradeRecord> records = tradeRecordRepository.findByFileReceipt_Id(receipt.getId());
            List<java.util.Map<String, Object>> acks = records.stream()
                    .filter(record -> record.getAckedAt() != null)
                    .map(record -> java.util.Map.<String, Object>of(
                            "tradeId", record.getTradeId(),
                            "status", record.getStatus().name(),
                            "message", Optional.ofNullable(record.getStatusMessage()).orElse(""),
                            "correlationId", record.getMxCorrelationId()))
                    .toList();
            java.util.Map<String, Object> payload = java.util.Map.of(
                    "fileId", receipt.getId(),
                    "acks", acks
            );
            byte[] data = objectMapper.writeValueAsBytes(payload);
            artifactService.storeArtifactBytes(
                    receipt,
                    ArtifactStage.ACK,
                    data,
                    "workflow3/acks",
                    receipt.getFileName() + ".acks.json",
                    "application/json",
                    true);
        } catch (Exception e) {
            log.warn("Failed to store ack snapshot for file {}", receipt.getId(), e);
        }
    }

    private boolean shouldSkipAutoProcessing(FileReceipt receipt) {
        return receipt.isPaused() || receipt.isIgnored() || receipt.isForceComplete();
    }
}
