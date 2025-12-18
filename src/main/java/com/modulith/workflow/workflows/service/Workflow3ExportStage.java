package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.platform.util.ChecksumService;
import com.modulith.workflow.sftp.SftpService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class Workflow3ExportStage {

    private static final Logger log = LoggerFactory.getLogger(Workflow3ExportStage.class);
    private final FileReceiptRepository fileReceiptRepository;
    private final TradeRecordRepository tradeRecordRepository;
    private final TradeService tradeService;
    private final WorkflowProperties workflowProperties;
    private final SftpService sftpService;
    private final AlertService alertService;
    private final StorageService storageService;
    private final ArtifactService artifactService;
    private final ChecksumService checksumService;

    @Transactional
    public void tryExport(Long fileId) {
        FileReceipt receipt = fileReceiptRepository.findByIdForUpdate(fileId).orElse(null);
        if (receipt == null) {
            return;
        }
        List<TradeRecord> acked = tradeRecordRepository.findByFileReceipt_IdAndStatusIn(
                fileId, List.of(TradeStatus.MUREX_ACKED));
        List<TradeRecord> toExport = acked.stream()
                .filter(record -> record.getExportedAt() == null)
                .collect(Collectors.toList());
        if (toExport.isEmpty()) {
            return;
        }
        boolean allAcked = allAcked(receipt);
        boolean cutoffReached = cutoffReached(receipt, toExport);
        if (!allAcked && !cutoffReached) {
            return;
        }
        exportTrades(receipt, toExport);
    }

    private boolean allAcked(FileReceipt receipt) {
        int expected = Optional.ofNullable(receipt.getRecordsProcessed()).orElse(0);
        if (expected <= 0) {
            return false;
        }
        long acked = tradeRecordRepository.countByFileReceipt_IdAndStatusIn(
                receipt.getId(), List.of(TradeStatus.MUREX_ACKED, TradeStatus.EXPORTED));
        return acked >= expected;
    }

    private boolean cutoffReached(FileReceipt receipt, List<TradeRecord> toExport) {
        int cutoffSeconds = Optional.ofNullable(workflowProperties.getWorkflow3().getExportCutoffSeconds()).orElse(60);
        if (cutoffSeconds <= 0) {
            return false;
        }
        Instant cutoff = Instant.now().minusSeconds(cutoffSeconds);
        Instant oldestAck = toExport.stream()
                .map(TradeRecord::getAckedAt)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElse(receipt.getReceivedAt());
        return oldestAck != null && oldestAck.isBefore(cutoff);
    }

    private void exportTrades(FileReceipt receipt, List<TradeRecord> toExport) {
        try {
            String fileName = "workflow3-file" + receipt.getId() + "-exp-" + Instant.now().toEpochMilli() + ".csv";
            Path outboundDir = Path.of(workflowProperties.getWorkflow3().getOutboundPath());
            Files.createDirectories(outboundDir);
            Path local = outboundDir.resolve(fileName);
            String content = buildContent(receipt, toExport);
            Files.writeString(local, content, StandardCharsets.UTF_8);

            WorkflowProperties.Remote exportRemote = workflowProperties.getWorkflow3().getExportRemote();
            if (exportRemote == null || exportRemote.getHost() == null || exportRemote.getUser() == null || exportRemote.getPassword() == null) {
                exportRemote = workflowProperties.getWorkflow3().getRemote();
            }
            sftpService.pushFile(local, exportRemote, fileName);
            String key = storageService.store(local, storageService.buildKey("workflow3/export", fileName));
            artifactService.indexStoredArtifact(
                    receipt,
                    ArtifactStage.EXPORT,
                    receipt.getAttempt(),
                    key,
                    checksumService.sha256(local),
                    Optional.ofNullable(Files.probeContentType(local)).orElse("text/plain"),
                    Files.size(local),
                    false);

            tradeService.markExported(toExport, fileName);
            int exportedCount = (int) tradeRecordRepository.countByFileReceipt_IdAndStatusIn(
                    receipt.getId(), List.of(TradeStatus.EXPORTED));
            receipt.setRecordsExported(exportedCount);
            receipt.setExportFileName(fileName);
            receipt.setExportCorrelationId(fileName);
            receipt.setExportedAt(Instant.now());
            if (receipt.getRecordsExported() >= Optional.ofNullable(receipt.getRecordsProcessed()).orElse(0)) {
                receipt.setStatus(FileStatus.EXPORTED);
            } else {
                receipt.setStatus(FileStatus.PARTIAL_EXPORTED);
            }
            receipt.setExportError(null);
            fileReceiptRepository.save(receipt);
            log.info("Exported {} trades for file {} to {}", toExport.size(), receipt.getId(), fileName);
        } catch (Exception e) {
            receipt.setExportError(e.getMessage());
            fileReceiptRepository.save(receipt);
            alertService.createAlert(
                    "WORKFLOW3_EXPORT_FAIL",
                    AlertSeverity.CRITICAL,
                    "Failed exporting Workflow3 file " + receipt.getFileName() + ": " + e.getMessage(),
                    receipt.getCorrelationId(),
                    "workflow3");
            log.error("Failed to export trades for file {}", receipt.getId(), e);
        }
    }

    private String buildContent(FileReceipt receipt, List<TradeRecord> trades) {
        StringBuilder sb = new StringBuilder();
        sb.append("fileId=").append(receipt.getId()).append(System.lineSeparator());
        sb.append("tradeId,status,message").append(System.lineSeparator());
        trades.forEach(record -> sb.append(record.getTradeId())
                .append(",")
                .append(record.getStatus().name())
                .append(",")
                .append(Optional.ofNullable(record.getStatusMessage()).orElse(""))
                .append(System.lineSeparator()));
        return sb.toString();
    }
}
