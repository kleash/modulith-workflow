package com.modulith.workflow.workflows.w1.ops;

import com.modulith.workflow.platform.audit.ManualActionAuditService;
import com.modulith.workflow.platform.security.UserContext;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.ArtifactStoreIndex;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.ops.ArchiveSource;
import com.modulith.workflow.workflows.ops.RemoteOverride;
import com.modulith.workflow.workflows.ops.RetryArchiveRequest;
import com.modulith.workflow.workflows.ops.RetrySendRequest;
import com.modulith.workflow.workflows.ops.RetryTransformRequest;
import com.modulith.workflow.workflows.orchestration.FileStorageStage;
import com.modulith.workflow.workflows.orchestration.Workflow1SendStage;
import com.modulith.workflow.workflows.repository.ArtifactStoreIndexRepository;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.ArtifactService;
import com.modulith.workflow.workflows.service.Workflow1Service;
import com.modulith.workflow.workflows.service.WorkflowAttemptService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class Workflow1OpsServiceTest {

    @Mock
    private FileReceiptRepository fileReceiptRepository;
    @Mock
    private ArtifactStoreIndexRepository artifactStoreIndexRepository;
    @Mock
    private ArtifactService artifactService;
    @Mock
    private FileStorageStage fileStorageStage;
    @Mock
    private Workflow1Service workflow1Service;
    @Mock
    private Workflow1SendStage workflow1SendStage;
    @Mock
    private WorkflowAttemptService attemptService;
    @Mock
    private ManualActionAuditService auditService;
    @Mock
    private UserContext userContext;
    @Mock
    private StorageService storageService;

    @TempDir
    Path tempDir;

    @Test
    void retryTransformDryRunSkipsSideEffects() {
        Workflow1OpsService service = new Workflow1OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow1Service,
                workflow1SendStage,
                attemptService,
                new WorkflowProperties(),
                auditService,
                userContext,
                storageService
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(1L)
                .workflow("workflow1")
                .status(FileStatus.RECEIVED)
                .build();
        ArtifactStoreIndex archive = ArtifactStoreIndex.builder()
                .id(1L)
                .fileReceipt(receipt)
                .stage(ArtifactStage.ARCHIVE.name())
                .attempt(1)
                .build();
        when(fileReceiptRepository.findById(1L)).thenReturn(Optional.of(receipt));
        when(artifactStoreIndexRepository.findTopByFileReceiptIdAndStageOrderByAttemptDesc(
                1L, ArtifactStage.ARCHIVE.name())).thenReturn(Optional.of(archive));

        service.retryTransform(1L, new RetryTransformRequest(null, true, "dry-run"));

        verifyNoInteractions(workflow1Service);
        verifyNoInteractions(attemptService);
        verifyNoInteractions(auditService);
    }

    @Test
    void retrySendDryRunRejectsMissingArtifact() {
        Workflow1OpsService service = new Workflow1OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow1Service,
                workflow1SendStage,
                attemptService,
                new WorkflowProperties(),
                auditService,
                userContext,
                storageService
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(2L)
                .workflow("workflow1")
                .status(FileStatus.TRANSFORMED)
                .build();
        when(fileReceiptRepository.findById(2L)).thenReturn(Optional.of(receipt));
        when(artifactStoreIndexRepository.findTopByFileReceiptIdAndStageOrderByAttemptDesc(
                2L, ArtifactStage.TRANSFORMED.name())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.retrySend(2L, new RetrySendRequest(null, false, true, "dry-run")))
                .isInstanceOf(com.modulith.workflow.platform.error.OpsException.class);
    }

    @Test
    void retryArchiveFromInputStoresAndAudits() throws Exception {
        WorkflowProperties properties = new WorkflowProperties();
        properties.getWorkflow1().setInboundPath(tempDir.toString());
        Path inbound = tempDir.resolve("file1.dat");
        Files.write(inbound, "data".getBytes(StandardCharsets.UTF_8));
        Workflow1OpsService service = new Workflow1OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow1Service,
                workflow1SendStage,
                attemptService,
                properties,
                auditService,
                userContext,
                storageService
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(5L)
                .workflow("workflow1")
                .fileName("file1.dat")
                .status(FileStatus.RECEIVED)
                .correlationId("corr-1")
                .build();
        when(fileReceiptRepository.findById(5L)).thenReturn(Optional.of(receipt));
        when(userContext.username()).thenReturn("ops");

        service.retryArchive(5L, new RetryArchiveRequest(ArchiveSource.INPUT, false, false, "reason"));

        verify(fileStorageStage).store(receipt, inbound, "workflow1/archive");
        verify(attemptService).nextAttempt(receipt);
        verify(auditService).record(eq("W1_RETRY_ARCHIVE"), eq(5L), isNull(), eq("reason"), eq("ops"),
                eq("corr-1"), eq(true), nullable(String.class), nullable(String.class), isNull(), isNull());
    }

    @Test
    void retryTransformWithPatchArtifactReadsStorage() {
        Workflow1OpsService service = new Workflow1OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow1Service,
                workflow1SendStage,
                attemptService,
                new WorkflowProperties(),
                auditService,
                userContext,
                storageService
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(9L)
                .workflow("workflow1")
                .status(FileStatus.RECEIVED)
                .correlationId("corr-2")
                .build();
        ArtifactStoreIndex artifact = ArtifactStoreIndex.builder()
                .id(4L)
                .fileReceipt(receipt)
                .location("s3://bucket/archive")
                .build();
        when(fileReceiptRepository.findById(9L)).thenReturn(Optional.of(receipt));
        when(artifactStoreIndexRepository.findById(4L)).thenReturn(Optional.of(artifact));
        when(storageService.read("s3://bucket/archive")).thenReturn("payload".getBytes(StandardCharsets.UTF_8));
        when(userContext.username()).thenReturn("ops");

        service.retryTransform(9L, new RetryTransformRequest(4L, false, "reason"));

        verify(attemptService).nextAttempt(receipt);
        verify(workflow1Service).transform(eq(receipt), any(Path.class));
        verify(auditService).record(eq("W1_RETRY_TRANSFORM"), eq(9L), isNull(), eq("reason"), eq("ops"),
                eq("corr-2"), eq(true), nullable(String.class), nullable(String.class), isNull(), isNull());
    }

    @Test
    void retrySendResolvesRemoteOverrideAndCallsSend() throws Exception {
        WorkflowProperties properties = new WorkflowProperties();
        WorkflowProperties.Remote base = properties.getWorkflow1().getRemote();
        base.setHost("base-host");
        base.setPort(22);
        base.setUser("base-user");
        base.setPassword("base-pass");
        base.setPath("/base");
        Workflow1OpsService service = new Workflow1OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow1Service,
                workflow1SendStage,
                attemptService,
                properties,
                auditService,
                userContext,
                storageService
        );
        Path transformed = Files.createTempFile(tempDir, "w1-transformed", ".dat");
        FileReceipt receipt = FileReceipt.builder()
                .id(12L)
                .workflow("workflow1")
                .status(FileStatus.TRANSFORMED)
                .correlationId("corr-3")
                .build();
        when(fileReceiptRepository.findById(12L)).thenReturn(Optional.of(receipt));
        when(artifactService.materializeArtifact(12L, ArtifactStage.TRANSFORMED, null, "w1-transform"))
                .thenReturn(transformed);
        when(userContext.username()).thenReturn("ops");

        RetrySendRequest request = new RetrySendRequest(
                new RemoteOverride("override-host", 2022, null, null, "/override"),
                false,
                false,
                "reason"
        );
        service.retrySend(12L, request);

        ArgumentCaptor<WorkflowProperties.Remote> remoteCaptor = ArgumentCaptor.forClass(WorkflowProperties.Remote.class);
        verify(workflow1SendStage).send(eq(receipt), eq(transformed), remoteCaptor.capture());
        WorkflowProperties.Remote resolved = remoteCaptor.getValue();
        assertThat(resolved.getHost()).isEqualTo("override-host");
        assertThat(resolved.getPort()).isEqualTo(2022);
        assertThat(resolved.getUser()).isEqualTo("base-user");
        assertThat(resolved.getPath()).isEqualTo("/override");
    }
}
