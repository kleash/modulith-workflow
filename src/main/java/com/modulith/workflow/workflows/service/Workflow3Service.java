package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.fide.FideApiClient;
import com.modulith.workflow.kafka.KafkaAdapter;
import com.modulith.workflow.sdw.SdwClient;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.domain.TradeType;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class Workflow3Service {

    private static final Logger log = LoggerFactory.getLogger(Workflow3Service.class);
    private final FileReceiptRepository fileReceiptRepository;
    private final TradeService tradeService;
    private final KafkaAdapter kafkaAdapter;
    private final SdwClient sdwClient;
    private final FideApiClient fideApiClient;
    private final WorkflowLauncher workflowLauncher;
    private final AlertService alertService;
    private final StorageService storageService;
    private final WorkflowProperties workflowProperties;

    public Map<String, Object> processTrades(Long fileId, String localPath, String processInstanceId) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new IllegalArgumentException("File receipt not found " + fileId));
        ensureArchived(receipt, localPath);

        try {
            List<TradeLine> trades = parse(localPath, receipt);
            handleMissingTypes(trades, receipt);

            List<TradeRecord> records = new ArrayList<>();
            for (TradeLine line : trades) {
                TradeRecord record = tradeService.createTradeRecord(line.tradeId, line.typeCode, line.payload, receipt);
                kafkaAdapter.sendTrade(record, receipt.getId());
                records.add(record);
            }

            receipt.setStatus(FileStatus.ACK_PENDING);
            receipt.setRecordsProcessed(trades.size());
            fileReceiptRepository.save(receipt);

            List<TradeRecord> acked = waitForAcks(receipt, records, processInstanceId);
            Map<String, Object> ackPayload = buildAckPayload(receipt, acked);
            log.info("Workflow3 processed {} trades for file {}", trades.size(), receipt.getFileName());
            return ackPayload;
        } catch (Exception e) {
            receipt.setStatus(FileStatus.FAILED);
            receipt.setError(e.getMessage());
            fileReceiptRepository.save(receipt);
            alertService.createAlert(
                    "WORKFLOW3_PROCESS_FAIL",
                    AlertSeverity.CRITICAL,
                    "Workflow3 failed for " + receipt.getFileName() + ": " + e.getMessage(),
                    receipt.getCorrelationId(),
                    "workflow3");
            workflowLauncher.markFailed(processInstanceId);
            throw new IllegalStateException("Failed processing workflow3 trades", e);
        }
    }

    public void sendAckToFide(Long fileId, Map<String, Object> ackPayload, String processInstanceId) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new IllegalArgumentException("File receipt not found " + fileId));
        try {
            boolean sent = fideApiClient.sendAck(ackPayload);
            if (!sent) {
                throw new IllegalStateException("Fide API ack failed");
            }
            receipt.setStatus(FileStatus.ACKED);
            fileReceiptRepository.save(receipt);
            workflowLauncher.markCompleted(processInstanceId);
            log.info("Sent ack to Fide for file {}", fileId);
        } catch (Exception e) {
            receipt.setStatus(FileStatus.FAILED);
            receipt.setError(e.getMessage());
            fileReceiptRepository.save(receipt);
            alertService.createAlert(
                    "WORKFLOW3_FIDE_ACK_FAIL",
                    AlertSeverity.CRITICAL,
                    "Unable to ack Fide for file " + receipt.getFileName(),
                    receipt.getCorrelationId(),
                    "workflow3");
            workflowLauncher.markFailed(processInstanceId);
            throw new IllegalStateException("Failed to ack Fide", e);
        }
    }

    private List<TradeLine> parse(String localPath, FileReceipt receipt) throws Exception {
        List<String> lines = Files.readAllLines(Path.of(localPath));
        List<TradeLine> trades = new ArrayList<>();
        int failed = 0;
        for (String line : lines) {
            if (line == null || line.trim().isEmpty()) {
                continue;
            }
            String[] parts = line.split(",");
            if (parts.length < 3) {
                failed++;
                continue;
            }
            trades.add(new TradeLine(parts[0].trim(), parts[1].trim(), parts[2].trim()));
        }
        receipt.setRecordsFailed(failed);
        if (failed > 0) {
            alertService.createAlert(
                    "WORKFLOW3_PARSE_PARTIAL",
                    AlertSeverity.WARNING,
                    "Parsed with " + failed + " invalid rows for " + receipt.getFileName(),
                    receipt.getCorrelationId(),
                    "workflow3");
        }
        if (trades.isEmpty()) {
            throw new IllegalStateException("No valid trades in file " + receipt.getFileName());
        }
        return trades;
    }

    private void handleMissingTypes(List<TradeLine> trades, FileReceipt receipt) {
        Set<String> typeCodes = trades.stream().map(t -> t.typeCode).collect(Collectors.toSet());
        Set<String> missing = tradeService.missingTypes(typeCodes);
        if (missing.isEmpty()) {
            return;
        }
        boolean ok = sdwClient.requestTradeTypes(missing);
        if (!ok) {
            alertService.createAlert(
                    "WORKFLOW3_SDW_FAIL",
                    AlertSeverity.CRITICAL,
                    "SDW failed to return trade types " + missing,
                    receipt.getCorrelationId(),
                    "workflow3");
            throw new IllegalStateException("SDW enrichment failed");
        }
        List<TradeType> enriched = missing.stream()
                .map(code -> TradeType.builder()
                        .code(code)
                        .description("SDW-enriched " + code)
                        .source("SDW")
                        .build())
                .collect(Collectors.toList());
        tradeService.upsertTradeTypes(enriched);
        log.info("Enriched {} missing trade types from SDW", missing.size());
    }

    private List<TradeRecord> waitForAcks(FileReceipt receipt, List<TradeRecord> records, String processInstanceId) throws InterruptedException {
        int timeoutSeconds = Optional.ofNullable(workflowProperties.getWorkflow3().getAckTimeoutSeconds()).orElse(20);
        if (timeoutSeconds <= 0) {
            records.forEach(record -> tradeService.handleAck(record.getMxCorrelationId(), "ACK", "Ack timeout disabled"));
            return tradeService.findByTradeIds(records.stream().map(TradeRecord::getTradeId).toList());
        }
        Duration timeout = Duration.ofSeconds(timeoutSeconds);
        Instant deadline = Instant.now().plus(timeout);
        List<String> correlationIds = records.stream()
                .map(TradeRecord::getMxCorrelationId)
                .collect(Collectors.toList());

        while (Instant.now().isBefore(deadline)) {
            List<TradeRecord> refreshed = tradeService.findByCorrelationIds(correlationIds);
            if (refreshed.size() == correlationIds.size()
                    && refreshed.stream().allMatch(r -> TradeStatus.ACKED.equals(r.getStatus()))) {
                return refreshed;
            }
            if (refreshed.stream().anyMatch(r -> TradeStatus.FAILED.equals(r.getStatus()))) {
                alertService.createAlert(
                        "WORKFLOW3_ACK_FAILED",
                        AlertSeverity.CRITICAL,
                        "MX returned failure ack for file " + receipt.getFileName(),
                        receipt.getCorrelationId(),
                        "workflow3");
                throw new IllegalStateException("One or more trades failed to ack");
            }
            Thread.sleep(500);
        }

        alertService.createAlert(
                "WORKFLOW3_ACK_TIMEOUT",
                AlertSeverity.WARNING,
                "Timed out waiting for MX acks for file " + receipt.getFileName(),
                receipt.getCorrelationId(),
                "workflow3");
        workflowLauncher.markFailed(processInstanceId);
        throw new IllegalStateException("Timed out waiting for acks");
    }

    private Map<String, Object> buildAckPayload(FileReceipt receipt, List<TradeRecord> acked) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("fileId", receipt.getId());
        List<Map<String, Object>> tradeAcks = acked.stream().map(record -> {
            Map<String, Object> ack = new HashMap<>();
            ack.put("tradeId", record.getTradeId());
            ack.put("status", record.getStatus().name());
            ack.put("message", record.getStatusMessage());
            return ack;
        }).collect(Collectors.toList());
        payload.put("tradeAcks", tradeAcks);
        return payload;
    }

    private void ensureArchived(FileReceipt receipt, String localPath) {
        if (receipt.getS3Key() != null) {
            return;
        }
        String key = storageService.store(Path.of(localPath),
                storageService.buildKey("workflow3/raw", receipt.getFileName()));
        receipt.setS3Key(key);
        receipt.setStatus(FileStatus.STORED);
    }

    private record TradeLine(String tradeId, String typeCode, String payload) {
    }
}
