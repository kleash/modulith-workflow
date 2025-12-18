package com.modulith.workflow.workflows.service;

import com.modulith.workflow.platform.util.ChecksumService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.ArtifactStoreIndex;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.repository.ArtifactStoreIndexRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class ArtifactService {

    private final ArtifactStoreIndexRepository repository;
    private final StorageService storageService;
    private final ChecksumService checksumService;

    @Transactional
    public ArtifactStoreIndex storeArtifact(FileReceipt receipt,
                                            ArtifactStage stage,
                                            Path localPath,
                                            String prefix,
                                            String contentType,
                                            boolean overwrite) {
        int attempt = Optional.ofNullable(receipt.getAttempt()).orElse(1);
        if (!overwrite) {
            Optional<ArtifactStoreIndex> existing = repository.findByFileReceiptIdAndStageAndAttempt(
                    receipt.getId(), stage.name(), attempt);
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        try {
            String key = storageService.store(localPath, storageService.buildKey(prefix, localPath.getFileName().toString()));
            String checksum = checksumService.sha256(localPath);
            long size = Files.size(localPath);
            return indexStoredArtifact(receipt, stage, attempt, key, checksum, contentType, size, overwrite);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to store artifact for stage " + stage, e);
        }
    }

    @Transactional
    public ArtifactStoreIndex storeArtifactBytes(FileReceipt receipt,
                                                 ArtifactStage stage,
                                                 byte[] data,
                                                 String prefix,
                                                 String fileName,
                                                 String contentType,
                                                 boolean overwrite) {
        int attempt = Optional.ofNullable(receipt.getAttempt()).orElse(1);
        if (!overwrite) {
            Optional<ArtifactStoreIndex> existing = repository.findByFileReceiptIdAndStageAndAttempt(
                    receipt.getId(), stage.name(), attempt);
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        String key = storageService.storeBytes(data, storageService.buildKey(prefix, fileName));
        String checksum = checksumService.sha256(data);
        return indexStoredArtifact(receipt, stage, attempt, key, checksum, contentType, (long) data.length, overwrite);
    }

    @Transactional
    public ArtifactStoreIndex indexStoredArtifact(FileReceipt receipt,
                                                  ArtifactStage stage,
                                                  Integer attempt,
                                                  String location,
                                                  String checksum,
                                                  String contentType,
                                                  Long sizeBytes,
                                                  boolean overwrite) {
        Integer safeAttempt = attempt != null ? attempt : Optional.ofNullable(receipt.getAttempt()).orElse(1);
        Optional<ArtifactStoreIndex> existing = repository.findByFileReceiptIdAndStageAndAttempt(
                receipt.getId(), stage.name(), safeAttempt);
        if (existing.isPresent()) {
            if (!overwrite) {
                return existing.get();
            }
            ArtifactStoreIndex index = existing.get();
            index.setLocation(location);
            index.setChecksum(checksum);
            index.setContentType(contentType);
            index.setSizeBytes(sizeBytes);
            return index;
        }
        ArtifactStoreIndex index = ArtifactStoreIndex.builder()
                .fileReceipt(receipt)
                .stage(stage.name())
                .attempt(safeAttempt)
                .location(location)
                .checksum(checksum)
                .contentType(contentType)
                .sizeBytes(sizeBytes)
                .build();
        return repository.save(index);
    }

    @Transactional(readOnly = true)
    public List<ArtifactStoreIndex> listArtifacts(Long fileId) {
        return repository.findByFileReceiptIdOrderByCreatedAtDesc(fileId);
    }

    @Transactional(readOnly = true)
    public ArtifactStoreIndex requireArtifact(Long fileId, ArtifactStage stage, Integer attempt) {
        if (attempt == null) {
            return repository.findTopByFileReceiptIdAndStageOrderByAttemptDesc(fileId, stage.name())
                    .orElseThrow(() -> new IllegalArgumentException("Artifact not found for stage " + stage));
        }
        return repository.findByFileReceiptIdAndStageAndAttempt(fileId, stage.name(), attempt)
                .orElseThrow(() -> new IllegalArgumentException("Artifact not found for stage " + stage + " attempt " + attempt));
    }

    @Transactional(readOnly = true)
    public ArtifactContent downloadArtifact(Long fileId, ArtifactStage stage, Integer attempt) {
        ArtifactStoreIndex artifact = requireArtifact(fileId, stage, attempt);
        byte[] data = storageService.read(artifact.getLocation());
        String contentType = Optional.ofNullable(artifact.getContentType()).orElse("application/octet-stream");
        String fileName = extractFileName(artifact.getLocation(), stage, attempt);
        return new ArtifactContent(data, contentType, fileName, Optional.ofNullable(artifact.getSizeBytes()).orElse((long) data.length));
    }

    @Transactional(readOnly = true)
    public Path materializeArtifact(Long fileId, ArtifactStage stage, Integer attempt, String prefix) {
        try {
            ArtifactContent content = downloadArtifact(fileId, stage, attempt);
            Path tmp = Files.createTempFile(prefix, "-" + content.fileName());
            Files.write(tmp, content.data());
            return tmp;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to materialize artifact for stage " + stage, e);
        }
    }

    private String extractFileName(String location, ArtifactStage stage, Integer attempt) {
        if (location == null) {
            return stage.name().toLowerCase() + "-" + Optional.ofNullable(attempt).orElse(0) + ".bin";
        }
        int idx = location.lastIndexOf('/');
        if (idx >= 0 && idx < location.length() - 1) {
            return location.substring(idx + 1);
        }
        int backslash = location.lastIndexOf('\\');
        if (backslash >= 0 && backslash < location.length() - 1) {
            return location.substring(backslash + 1);
        }
        return stage.name().toLowerCase() + "-" + Optional.ofNullable(attempt).orElse(0) + ".bin";
    }

    public record ArtifactContent(byte[] data, String contentType, String fileName, long sizeBytes) {
    }
}
