package com.modulith.workflow.workflows.service;

import com.modulith.workflow.platform.util.ChecksumService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.domain.FileDirection;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class WorkflowIngestionService {

    private final FileReceiptRepository fileReceiptRepository;
    private final ChecksumService checksumService;
    private final StorageService storageService;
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

}
