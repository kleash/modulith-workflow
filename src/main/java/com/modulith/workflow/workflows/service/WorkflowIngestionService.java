package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.platform.util.ChecksumService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileDirection;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.time.*;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class WorkflowIngestionService {

    private final WorkflowProperties properties;
    private final FileReceiptRepository fileReceiptRepository;
    private final ChecksumService checksumService;
    private final StorageService storageService;
    private final WorkflowLauncher workflowLauncher;
    private final AlertService alertService;

    @Transactional
    public FileReceipt ingestWorkflow1(Path filePath) {
        String checksum = checksumService.sha256(filePath);
        Optional<FileReceipt> existing = fileReceiptRepository.findByChecksum(checksum);
        if (existing.isPresent()) {
            return existing.get();
        }
        FileReceipt receipt = createReceipt("SDW", "workflow1", filePath.getFileName().toString(), checksum);
        String key = storageService.store(filePath, storageService.buildKey("workflow1/raw", filePath.getFileName().toString()));
        receipt.setS3Key(key);
        receipt.setStatus(FileStatus.STORED);
        receipt = fileReceiptRepository.save(receipt);

        Map<String, Object> vars = new HashMap<>();
        vars.put("fileId", receipt.getId());
        vars.put("fileName", receipt.getFileName());
        vars.put("s3Key", key);
        vars.put("localPath", filePath.toString());
        vars.put("slaDueDate", nextSlaDueDate(properties.getWorkflow1().getSlaTime()));
        vars.put("correlationId", receipt.getCorrelationId());
        var instance = workflowLauncher.start("workflow1", businessKey(receipt), vars);
        receipt.setActivitiInstanceId(instance.getActivitiInstanceId());
        return receipt;
    }

    @Transactional
    public FileReceipt ingestWorkflow2(Path filePath) {
        String checksum = checksumService.sha256(filePath);
        Optional<FileReceipt> existing = fileReceiptRepository.findByChecksum(checksum);
        if (existing.isPresent()) {
            return existing.get();
        }
        FileReceipt receipt = createReceipt("MX", "workflow2", filePath.getFileName().toString(), checksum);
        String key = storageService.store(filePath, storageService.buildKey("workflow2/raw", filePath.getFileName().toString()));
        receipt.setS3Key(key);
        receipt.setStatus(FileStatus.STORED);
        receipt = fileReceiptRepository.save(receipt);

        Map<String, Object> vars = new HashMap<>();
        vars.put("fileId", receipt.getId());
        vars.put("fileName", receipt.getFileName());
        vars.put("s3Key", key);
        vars.put("localPath", filePath.toString());
        vars.put("correlationId", receipt.getCorrelationId());
        var instance = workflowLauncher.start("workflow2", businessKey(receipt), vars);
        receipt.setActivitiInstanceId(instance.getActivitiInstanceId());
        return receipt;
    }

    @Transactional
    public FileReceipt ingestWorkflow3(Path filePath) {
        String checksum = checksumService.sha256(filePath);
        Optional<FileReceipt> existing = fileReceiptRepository.findByChecksum(checksum);
        if (existing.isPresent()) {
            return existing.get();
        }
        FileReceipt receipt = createReceipt("FIDE", "workflow3", filePath.getFileName().toString(), checksum);
        String key = storageService.store(filePath, storageService.buildKey("workflow3/raw", filePath.getFileName().toString()));
        receipt.setS3Key(key);
        receipt.setStatus(FileStatus.STORED);
        receipt = fileReceiptRepository.save(receipt);

        Map<String, Object> vars = new HashMap<>();
        vars.put("fileId", receipt.getId());
        vars.put("fileName", receipt.getFileName());
        vars.put("s3Key", key);
        vars.put("localPath", filePath.toString());
        vars.put("correlationId", receipt.getCorrelationId());
        var instance = workflowLauncher.start("workflow3", businessKey(receipt), vars);
        receipt.setActivitiInstanceId(instance.getActivitiInstanceId());
        return receipt;
    }

    private FileReceipt createReceipt(String source, String workflow, String fileName, String checksum) {
        FileReceipt receipt = FileReceipt.builder()
                .sourceSystem(source)
                .workflow(workflow)
                .fileName(fileName)
                .checksum(checksum)
                .direction(FileDirection.INBOUND)
                .status(FileStatus.RECEIVED)
                .recordsProcessed(0)
                .recordsFailed(0)
                .receivedAt(Instant.now())
                .correlationId(UUID.randomUUID().toString())
                .build();
        return fileReceiptRepository.save(receipt);
    }

    private String businessKey(FileReceipt receipt) {
        return receipt.getWorkflow() + "-" + receipt.getId();
    }

    private String nextSlaDueDate(String slaTime) {
        LocalTime sla = LocalTime.parse(slaTime);
        LocalDate today = LocalDate.now();
        ZonedDateTime due = ZonedDateTime.of(today, sla, ZoneId.systemDefault());
        if (due.isBefore(ZonedDateTime.now())) {
            due = due.plusDays(1);
        }
        return due.toOffsetDateTime().toString();
    }
}
