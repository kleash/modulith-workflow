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
import com.modulith.workflow.workflows.service.Workflow3Service;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class Workflow3AckCoordinator {

    private static final Logger log = LoggerFactory.getLogger(Workflow3AckCoordinator.class);
    private final TradeService tradeService;
    private final TradeRecordRepository tradeRecordRepository;
    private final FileReceiptRepository fileReceiptRepository;
    private final Workflow3Service workflow3Service;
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
            fileReceiptRepository.findById(fileId).ifPresent(receipt -> {
                receipt.setStatus(FileStatus.FAILED);
                receipt.setError("MX nack for trade " + record.getTradeId());
                fileReceiptRepository.save(receipt);
                alertService.createAlert(
                        "WORKFLOW3_ACK_FAILED",
                        AlertSeverity.CRITICAL,
                        "MX returned failure for " + record.getTradeId(),
                        receipt.getCorrelationId(),
                        "workflow3");
            });
        }
        tryFinalize(fileId);
    }

    @Scheduled(fixedDelayString = "PT15S")
    public void scanPendingAcks() {
        fileReceiptRepository.findByStatus(FileStatus.ACK_PENDING)
                .forEach(receipt -> {
                    tryFinalize(receipt.getId());
                    checkTimeout(receipt);
                });
    }

    private void tryFinalize(Long fileId) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId).orElse(null);
        if (receipt == null || FileStatus.ACKED.equals(receipt.getStatus()) || FileStatus.FAILED.equals(receipt.getStatus())) {
            return;
        }
        int expected = Optional.ofNullable(receipt.getRecordsProcessed()).orElse(0);
        if (expected <= 0) {
            return;
        }
        long acked = tradeRecordRepository.countByFileReceipt_IdAndStatus(fileId, TradeStatus.ACKED);
        if (acked == expected) {
            Map<String, Object> payload = workflow3Service.buildAckPayload(fileId);
            workflow3Service.sendAckToFide(fileId, payload);
        }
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
        if (oldestSend != null && oldestSend.isBefore(cutoff) && FileStatus.ACK_PENDING.equals(receipt.getStatus())) {
            receipt.setStatus(FileStatus.FAILED);
            receipt.setError("Ack timeout after " + timeoutSeconds + "s");
            fileReceiptRepository.save(receipt);
            records.stream()
                    .filter(r -> !TradeStatus.ACKED.equals(r.getStatus()))
                    .forEach(r -> tradeService.markFailed(r.getTradeId(), "Ack timeout"));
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
