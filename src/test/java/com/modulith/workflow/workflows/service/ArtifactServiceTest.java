package com.modulith.workflow.workflows.service;

import com.modulith.workflow.platform.util.ChecksumService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.ArtifactStoreIndex;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.repository.ArtifactStoreIndexRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ArtifactServiceTest {

    @Mock
    private ArtifactStoreIndexRepository repository;
    @Mock
    private StorageService storageService;
    @Mock
    private ChecksumService checksumService;

    @InjectMocks
    private ArtifactService artifactService;

    @Test
    void indexStoredArtifactIsIdempotent() {
        FileReceipt receipt = FileReceipt.builder().id(1L).attempt(1).build();
        ArtifactStoreIndex existing = ArtifactStoreIndex.builder()
                .id(99L)
                .fileReceipt(receipt)
                .stage(ArtifactStage.ARCHIVE.name())
                .attempt(1)
                .location("s3://archive/file")
                .build();
        when(repository.findByFileReceiptIdAndStageAndAttempt(1L, ArtifactStage.ARCHIVE.name(), 1))
                .thenReturn(Optional.of(existing));

        ArtifactStoreIndex result = artifactService.indexStoredArtifact(
                receipt,
                ArtifactStage.ARCHIVE,
                1,
                "s3://archive/file",
                "chk",
                "text/plain",
                12L,
                false);

        assertThat(result).isSameAs(existing);
        verify(repository, never()).save(any());
    }
}
