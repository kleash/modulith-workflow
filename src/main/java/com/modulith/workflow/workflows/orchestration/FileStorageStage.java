package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

@Component
@RequiredArgsConstructor
public class FileStorageStage {

    private final StorageService storageService;
    private final FileReceiptRepository fileReceiptRepository;

    @Retryable(maxAttempts = 3, backoff = @Backoff(delay = 500, multiplier = 2))
    public String store(FileReceipt receipt, Path localPath, String prefix) {
        String key = storageService.store(localPath, storageService.buildKey(prefix, receipt.getFileName()));
        receipt.setS3Key(key);
        receipt.setStatus(FileStatus.STORED);
        fileReceiptRepository.save(receipt);
        return key;
    }
}
