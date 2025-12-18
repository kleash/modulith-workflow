package com.modulith.workflow.workflows.service;

import com.modulith.workflow.platform.util.ChecksumService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.sftp.SftpService;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class Workflow1Service {

    private static final Logger log = LoggerFactory.getLogger(Workflow1Service.class);
    private final FileReceiptRepository fileReceiptRepository;
    private final StorageService storageService;
    private final ArtifactService artifactService;
    private final ChecksumService checksumService;
    private final SftpService sftpService;

    public Path transform(FileReceipt receipt, Path localPath) {
        try {
            String content = Files.readString(localPath);
            String transformed = "FIDE|" + content;
            Path tmp = Files.createTempFile("fide-", ".dat");
            Files.writeString(tmp, transformed, StandardCharsets.UTF_8);
            String key = storageService.store(tmp, storageService.buildKey("workflow1/transformed", receipt.getFileName()));
            receipt.setTransformedKey(key);
            receipt.setStatus(FileStatus.TRANSFORMED);
            fileReceiptRepository.save(receipt);
            artifactService.indexStoredArtifact(
                    receipt,
                    ArtifactStage.TRANSFORMED,
                    receipt.getAttempt(),
                    key,
                    checksumService.sha256(tmp),
                    Optional.ofNullable(Files.probeContentType(tmp)).orElse("text/plain"),
                    Files.size(tmp),
                    false);
            log.info("Transformed file {} -> key {}", receipt.getFileName(), key);
            return tmp;
        } catch (Exception e) {
            receipt.setStatus(FileStatus.FAILED);
            receipt.setError(e.getMessage());
            receipt.setLastError(e.getMessage());
            fileReceiptRepository.save(receipt);
            throw new IllegalStateException("Transformation failed", e);
        }
    }

    public void sendToFide(FileReceipt receipt, Path transformedLocalPath, com.modulith.workflow.workflows.config.WorkflowProperties.Remote remote, String remoteFileName) {
        try {
            sftpService.pushFile(transformedLocalPath, remote, remoteFileName);
            receipt.setStatus(FileStatus.SENT);
            fileReceiptRepository.save(receipt);
            log.info("Sent transformed file {} to {}", transformedLocalPath, remote.getHost());
        } catch (Exception e) {
            receipt.setStatus(FileStatus.FAILED);
            receipt.setError(e.getMessage());
            receipt.setLastError(e.getMessage());
            fileReceiptRepository.save(receipt);
            throw new IllegalStateException("Send to Fide failed", e);
        }
    }
}
