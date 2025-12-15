package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.domain.TradeType;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class Workflow2Service {

    private static final Logger log = LoggerFactory.getLogger(Workflow2Service.class);
    private final TradeService tradeService;
    private final FileReceiptRepository fileReceiptRepository;
    private final StorageService storageService;
    private final AlertService alertService;
    private final WorkflowLauncher workflowLauncher;

    @Transactional
    public void parseAndUpsert(Long fileId, String localPath, String processInstanceId) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new IllegalArgumentException("File receipt not found " + fileId));
        if (FileStatus.PARSED.equals(receipt.getStatus())) {
            log.info("Workflow2 skipping already parsed file {}", fileId);
            workflowLauncher.markCompleted(processInstanceId);
            return;
        }

        try {
            ensureArchived(localPath, receipt);
            List<String> lines = Files.readAllLines(Path.of(localPath));
            List<TradeType> types = new ArrayList<>();
            int failed = 0;
            for (String line : lines) {
                if (line == null || line.trim().isEmpty()) {
                    continue;
                }
                String[] parts = line.split(",");
                if (parts.length < 2) {
                    failed++;
                    continue;
                }
                types.add(TradeType.builder()
                        .code(parts[0].trim())
                        .description(parts[1].trim())
                        .source("MX")
                        .build());
            }

            if (!types.isEmpty()) {
                tradeService.upsertTradeTypes(types);
            }

            receipt.setRecordsProcessed(types.size());
            receipt.setRecordsFailed(failed);
            receipt.setStatus(FileStatus.PARSED);
            receipt.setError(failed > 0 ? "Skipped " + failed + " invalid rows" : null);
            fileReceiptRepository.save(receipt);

            if (failed > 0) {
                alertService.createAlert(
                        "WORKFLOW2_PARSE_PARTIAL",
                        AlertSeverity.WARNING,
                        "Parsed with " + failed + " invalid rows for " + receipt.getFileName(),
                        receipt.getCorrelationId(),
                        "workflow2");
            }

            workflowLauncher.markCompleted(processInstanceId);
            log.info("Workflow2 parsed file {} processed={} failed={}", receipt.getFileName(), types.size(), failed);
        } catch (Exception e) {
            receipt.setStatus(FileStatus.FAILED);
            receipt.setError(e.getMessage());
            fileReceiptRepository.save(receipt);
            alertService.createAlert(
                    "WORKFLOW2_PARSE_FAIL",
                    AlertSeverity.CRITICAL,
                    "Failed to parse workflow2 file " + receipt.getFileName() + ": " + e.getMessage(),
                    receipt.getCorrelationId(),
                    "workflow2");
            workflowLauncher.markFailed(processInstanceId);
            throw new IllegalStateException("Failed to parse trade types", e);
        }
    }

    private void ensureArchived(String localPath, FileReceipt receipt) {
        if (receipt.getS3Key() != null) {
            return;
        }
        String key = storageService.store(Path.of(localPath),
                storageService.buildKey("workflow2/raw", receipt.getFileName()));
        receipt.setS3Key(key);
        receipt.setStatus(FileStatus.STORED);
    }
}
