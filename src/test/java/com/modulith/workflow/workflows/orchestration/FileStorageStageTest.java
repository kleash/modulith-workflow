package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.ArtifactService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FileStorageStageTest {

    @Mock
    private StorageService storageService;
    @Mock
    private FileReceiptRepository fileReceiptRepository;
    @Mock
    private ArtifactService artifactService;

    @InjectMocks
    private FileStorageStage stage;

    @Test
    void storesAndUpdatesReceipt() {
        FileReceipt receipt = FileReceipt.builder().id(1L).fileName("file.txt").status(FileStatus.RECEIVED).build();
        when(storageService.buildKey(any(), any())).thenReturn("prefix/file.txt");
        when(storageService.store(any(), any())).thenReturn("prefix/file.txt");

        Path tmp = null;
        try {
            tmp = java.nio.file.Files.createTempFile("archive", ".txt");
            java.nio.file.Files.writeString(tmp, "data");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        String key = stage.store(receipt, tmp, "prefix");

        assertThat(key).isEqualTo("prefix/file.txt");
        assertThat(receipt.getS3Key()).isEqualTo("prefix/file.txt");
        assertThat(receipt.getStatus()).isEqualTo(FileStatus.STORED);
        verify(fileReceiptRepository).save(receipt);
    }
}
