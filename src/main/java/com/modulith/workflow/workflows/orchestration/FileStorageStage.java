package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.ArtifactService;
import lombok.RequiredArgsConstructor;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class FileStorageStage {

    private final StorageService storageService;
    private final FileReceiptRepository fileReceiptRepository;
    private final ArtifactService artifactService;

    @Retryable(maxAttempts = 3, backoff = @Backoff(delay = 500, multiplier = 2))
    public String store(FileReceipt receipt, Path localPath, String prefix) {
        try {
            String key = storageService.store(localPath, storageService.buildKey(prefix, receipt.getFileName()));
            receipt.setS3Key(key);
            receipt.setStatus(FileStatus.STORED);
            fileReceiptRepository.save(receipt);
            String contentType = Optional.ofNullable(java.nio.file.Files.probeContentType(localPath))
                    .orElse("application/octet-stream");
            long size = java.nio.file.Files.size(localPath);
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
            return key;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to store archive artifact", e);
        }
    }
}
