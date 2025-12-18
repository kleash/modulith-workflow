package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.domain.TradeType;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class Workflow2Service {

    private static final Logger log = LoggerFactory.getLogger(Workflow2Service.class);
    private final TradeService tradeService;
    private final FileReceiptRepository fileReceiptRepository;
    private final StorageService storageService;
    private final AlertService alertService;
    private final ArtifactService artifactService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Transactional
    public void parseAndUpsert(Long fileId, String localPath) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new IllegalArgumentException("File receipt not found " + fileId));
        if (FileStatus.PARSED.equals(receipt.getStatus())) {
            log.info("Workflow2 skipping already parsed file {}", fileId);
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
            receipt.setLastError(receipt.getError());
            fileReceiptRepository.save(receipt);
            storeParsedSnapshot(receipt, types, failed);

            if (failed > 0) {
                alertService.createAlert(
                        "WORKFLOW2_PARSE_PARTIAL",
                        AlertSeverity.WARNING,
                        "Parsed with " + failed + " invalid rows for " + receipt.getFileName(),
                        receipt.getCorrelationId(),
                        "workflow2");
            }

            log.info("Workflow2 parsed file {} processed={} failed={}", receipt.getFileName(), types.size(), failed);
        } catch (Exception e) {
            receipt.setStatus(FileStatus.FAILED);
            receipt.setError(e.getMessage());
            receipt.setLastError(e.getMessage());
            fileReceiptRepository.save(receipt);
            alertService.createAlert(
                    "WORKFLOW2_PARSE_FAIL",
                    AlertSeverity.CRITICAL,
                    "Failed to parse workflow2 file " + receipt.getFileName() + ": " + e.getMessage(),
                    receipt.getCorrelationId(),
                    "workflow2");
            throw new IllegalStateException("Failed to parse trade types", e);
        }
    }

    private void storeParsedSnapshot(FileReceipt receipt, List<TradeType> types, int failed) {
        try {
            List<Map<String, String>> snapshot = types.stream()
                    .map(type -> Map.of(
                            "code", type.getCode(),
                            "description", type.getDescription(),
                            "source", type.getSource()))
                    .toList();
            Map<String, Object> payload = Map.of(
                    "fileId", receipt.getId(),
                    "fileName", receipt.getFileName(),
                    "processed", types.size(),
                    "failed", failed,
                    "types", snapshot
            );
            byte[] data = objectMapper.writeValueAsBytes(payload);
            artifactService.storeArtifactBytes(
                    receipt,
                    ArtifactStage.PARSED,
                    data,
                    "workflow2/parsed",
                    receipt.getFileName() + ".parsed.json",
                    "application/json",
                    false);
        } catch (Exception e) {
            log.warn("Failed to store parsed snapshot for file {}", receipt.getId(), e);
        }
    }

    private void ensureArchived(String localPath, FileReceipt receipt) {
        if (receipt.getS3Key() != null) {
            return;
        }
        String key = storageService.store(Path.of(localPath),
                storageService.buildKey("workflow2/archive", receipt.getFileName()));
        receipt.setS3Key(key);
        receipt.setStatus(FileStatus.STORED);
        try {
            String contentType = Optional.ofNullable(Files.probeContentType(Path.of(localPath)))
                    .orElse("application/octet-stream");
            long size = Files.size(Path.of(localPath));
            artifactService.indexStoredArtifact(
                    receipt,
                    ArtifactStage.RAW,
                    receipt.getAttempt(),
                    key,
                    receipt.getChecksum(),
                    contentType,
                    size,
                    false);
            artifactService.indexStoredArtifact(
                    receipt,
                    ArtifactStage.ARCHIVE,
                    receipt.getAttempt(),
                    key,
                    receipt.getChecksum(),
                    contentType,
                    size,
                    false);
        } catch (Exception e) {
            log.warn("Failed to index archive artifact for file {}", receipt.getId(), e);
        }
    }
}
