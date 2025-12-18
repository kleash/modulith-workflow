package com.modulith.workflow.workflows.service;

import com.modulith.workflow.platform.util.ChecksumService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.domain.ArtifactStage;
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
    private final ArtifactService artifactService;
    @Transactional
    public FileReceipt ingestWorkflow1(Path filePath) {
        String checksum = checksumService.sha256(filePath);
        Optional<FileReceipt> existing = fileReceiptRepository.findByChecksum(checksum);
        if (existing.isPresent()) {
            FileReceipt receipt = existing.get();
            if (receipt.getS3Key() == null) {
                archiveAndIndex(receipt, filePath, checksum, "workflow1/archive");
                fileReceiptRepository.save(receipt);
            }
            return receipt;
        }
        FileReceipt receipt = createReceipt("SDW", "workflow1", filePath.getFileName().toString(), checksum);
        archiveAndIndex(receipt, filePath, checksum, "workflow1/archive");
        receipt = fileReceiptRepository.save(receipt);

        return receipt;
    }

    @Transactional
    public FileReceipt ingestWorkflow2(Path filePath) {
        String checksum = checksumService.sha256(filePath);
        Optional<FileReceipt> existing = fileReceiptRepository.findByChecksum(checksum);
        if (existing.isPresent()) {
            FileReceipt receipt = existing.get();
            if (receipt.getS3Key() == null) {
                archiveAndIndex(receipt, filePath, checksum, "workflow2/archive");
                fileReceiptRepository.save(receipt);
            }
            return receipt;
        }
        FileReceipt receipt = createReceipt("MX", "workflow2", filePath.getFileName().toString(), checksum);
        archiveAndIndex(receipt, filePath, checksum, "workflow2/archive");
        receipt = fileReceiptRepository.save(receipt);

        return receipt;
    }

    @Transactional
    public FileReceipt ingestWorkflow3(Path filePath) {
        String checksum = checksumService.sha256(filePath);
        Optional<FileReceipt> existing = fileReceiptRepository.findByChecksum(checksum);
        if (existing.isPresent()) {
            FileReceipt receipt = existing.get();
            if (receipt.getS3Key() == null) {
                archiveAndIndex(receipt, filePath, checksum, "workflow3/archive");
                fileReceiptRepository.save(receipt);
            }
            return receipt;
        }
        FileReceipt receipt = createReceipt("FIDE", "workflow3", filePath.getFileName().toString(), checksum);
        archiveAndIndex(receipt, filePath, checksum, "workflow3/archive");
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

    private void archiveAndIndex(FileReceipt receipt, Path filePath, String checksum, String prefix) {
        try {
            String key = storageService.store(filePath, storageService.buildKey(prefix, filePath.getFileName().toString()));
            receipt.setS3Key(key);
            receipt.setStatus(FileStatus.STORED);
            String contentType = Optional.ofNullable(java.nio.file.Files.probeContentType(filePath))
                    .orElse("application/octet-stream");
            long size = java.nio.file.Files.size(filePath);
            artifactService.indexStoredArtifact(
                    receipt,
                    ArtifactStage.RAW,
                    receipt.getAttempt(),
                    key,
                    checksum,
                    contentType,
                    size,
                    false);
            artifactService.indexStoredArtifact(
                    receipt,
                    ArtifactStage.ARCHIVE,
                    receipt.getAttempt(),
                    key,
                    checksum,
                    contentType,
                    size,
                    false);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to archive inbound file", e);
        }
    }

}
