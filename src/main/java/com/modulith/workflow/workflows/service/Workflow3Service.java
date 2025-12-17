package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class Workflow3Service {

    private static final Logger log = LoggerFactory.getLogger(Workflow3Service.class);
    private final FileReceiptRepository fileReceiptRepository;
    private final TradeService tradeService;
    private final AlertService alertService;
    private final StorageService storageService;
    private final Workflow3TypeRequestService typeRequestService;

    public List<TradeRecord> parseAndPrepare(Long fileId, String localPath) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new IllegalArgumentException("File receipt not found " + fileId));
        ensureArchived(receipt, localPath);

        try {
            List<TradeLine> trades = parse(localPath, receipt);
            Set<String> typeCodes = trades.stream().map(t -> t.typeCode).collect(Collectors.toSet());
            Set<String> missing = tradeService.missingTypes(typeCodes);
            Map<String, String> requestIds = typeRequestService.requestMissingTypes(missing, receipt);

            List<TradeRecord> records = new ArrayList<>();
            for (TradeLine line : trades) {
                boolean typeReady = !missing.contains(line.typeCode);
                String requestId = requestIds.get(line.typeCode);
                TradeRecord record = tradeService.createTradeRecord(line.tradeId, line.typeCode, line.payload, receipt, typeReady, requestId);
                records.add(record);
            }

            receipt.setRecordsProcessed(trades.size());
            receipt.setStatus(FileStatus.TRADES_READY);
            fileReceiptRepository.save(receipt);
            log.info("Workflow3 parsed {} trades for file {}", trades.size(), receipt.getFileName());
            return records;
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
            throw new IllegalStateException("Failed processing workflow3 trades", e);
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
