package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.Workflow3ExportStage;
import com.modulith.workflow.workflows.service.Workflow3TypeRequestService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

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

    public void handleAck(String correlationId, String status, String message) {
        TradeRecord record = tradeService.handleAck(correlationId, status, message);
        if (record == null || record.getFileReceipt() == null) {
            log.warn("Ack received for unknown correlation {}", correlationId);
            return;
        }
        Long fileId = record.getFileReceipt().getId();
        if (!"ACK".equalsIgnoreCase(status) && !"OK".equalsIgnoreCase(status)) {
            alertService.createAlert(
                    "WORKFLOW3_ACK_FAILED",
                    AlertSeverity.CRITICAL,
                    "Murex returned failure for " + record.getTradeId(),
                    record.getFileReceipt().getCorrelationId(),
                    "workflow3");
        }
        updateFileCounters(fileId);
        exportStage.tryExport(fileId);
    }

    @Scheduled(fixedDelayString = "PT15S")
    public void scanPendingAcks() {
        fileReceiptRepository.findAll().stream()
                .filter(receipt -> receipt.getStatus() == FileStatus.AWAITING_ACKS
                        || receipt.getStatus() == FileStatus.PARTIAL_EXPORTED
                        || receipt.getStatus() == FileStatus.EXPORT_PENDING)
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
}
