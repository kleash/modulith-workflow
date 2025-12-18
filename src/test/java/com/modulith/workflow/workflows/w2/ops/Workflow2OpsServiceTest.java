package com.modulith.workflow.workflows.w2.ops;

import com.modulith.workflow.platform.audit.ManualActionAuditService;
import com.modulith.workflow.platform.security.UserContext;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.repository.TradeTypeRepository;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.ArtifactStoreIndex;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.ops.ArchiveSource;
import com.modulith.workflow.workflows.ops.RepairPatchType;
import com.modulith.workflow.workflows.ops.RetryArchiveRequest;
import com.modulith.workflow.workflows.ops.RetryParseRequest;
import com.modulith.workflow.workflows.orchestration.FileStorageStage;
import com.modulith.workflow.workflows.repository.ArtifactStoreIndexRepository;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.repository.RepairPatchRepository;
import com.modulith.workflow.workflows.service.ArtifactService;
import com.modulith.workflow.workflows.service.Workflow2Service;
import com.modulith.workflow.workflows.service.WorkflowAttemptService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class Workflow2OpsServiceTest {

    @Mock
    private FileReceiptRepository fileReceiptRepository;
    @Mock
    private ArtifactStoreIndexRepository artifactStoreIndexRepository;
    @Mock
    private ArtifactService artifactService;
    @Mock
    private FileStorageStage fileStorageStage;
    @Mock
    private Workflow2Service workflow2Service;
    @Mock
    private WorkflowAttemptService attemptService;
    @Mock
    private ManualActionAuditService auditService;
    @Mock
    private UserContext userContext;
    @Mock
    private StorageService storageService;
    @Mock
    private TradeTypeRepository tradeTypeRepository;
    @Mock
    private RepairPatchRepository repairPatchRepository;

    @TempDir
    Path tempDir;

    @Test
    void dryRunDoesNotInvokeSideEffects() {
        WorkflowProperties properties = new WorkflowProperties();
        Workflow2OpsService service = new Workflow2OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow2Service,
                attemptService,
                properties,
                auditService,
                userContext,
                storageService,
                tradeTypeRepository,
                repairPatchRepository
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(10L)
                .workflow("workflow2")
                .status(FileStatus.RECEIVED)
                .build();
        ArtifactStoreIndex archive = ArtifactStoreIndex.builder()
                .id(1L)
                .fileReceipt(receipt)
                .stage(ArtifactStage.ARCHIVE.name())
                .attempt(1)
                .build();

        when(fileReceiptRepository.findById(10L)).thenReturn(Optional.of(receipt));
        when(artifactStoreIndexRepository.findTopByFileReceiptIdAndStageOrderByAttemptDesc(
                10L, ArtifactStage.ARCHIVE.name())).thenReturn(Optional.of(archive));

        service.retryParse(10L, new RetryParseRequest(null, true, "dry-run"));

        verifyNoInteractions(workflow2Service);
        verifyNoInteractions(attemptService);
        verifyNoInteractions(auditService);
        verifyNoInteractions(storageService);
    }

    @Test
    void retryArchiveFromInputStoresAndAudits() throws Exception {
        WorkflowProperties properties = new WorkflowProperties();
        properties.getWorkflow2().setInboundPath(tempDir.toString());
        Path inbound = tempDir.resolve("w2.dat");
        Files.write(inbound, "data".getBytes(StandardCharsets.UTF_8));
        Workflow2OpsService service = new Workflow2OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow2Service,
                attemptService,
                properties,
                auditService,
                userContext,
                storageService,
                tradeTypeRepository,
                repairPatchRepository
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(20L)
                .workflow("workflow2")
                .fileName("w2.dat")
                .status(FileStatus.RECEIVED)
                .correlationId("corr-20")
                .build();
        when(fileReceiptRepository.findById(20L)).thenReturn(Optional.of(receipt));
        when(userContext.username()).thenReturn("ops");

        service.retryArchive(20L, new RetryArchiveRequest(ArchiveSource.INPUT, false, false, "reason"));

        verify(fileStorageStage).store(receipt, inbound, "workflow2/archive");
        verify(attemptService).nextAttempt(receipt);
        verify(auditService).record(eq("W2_RETRY_ARCHIVE"), eq(20L), isNull(), eq("reason"), eq("ops"),
                eq("corr-20"), eq(true), nullable(String.class), nullable(String.class), isNull(), isNull());
    }

    @Test
    void retryParseWithReplaceArtifactReadsStorage() {
        Workflow2OpsService service = new Workflow2OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow2Service,
                attemptService,
                new WorkflowProperties(),
                auditService,
                userContext,
                storageService,
                tradeTypeRepository,
                repairPatchRepository
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(21L)
                .workflow("workflow2")
                .status(FileStatus.RECEIVED)
                .correlationId("corr-21")
                .build();
        ArtifactStoreIndex artifact = ArtifactStoreIndex.builder()
                .id(3L)
                .fileReceipt(receipt)
                .location("s3://bucket/replace")
                .build();
        when(fileReceiptRepository.findById(21L)).thenReturn(Optional.of(receipt));
        when(artifactStoreIndexRepository.findById(3L)).thenReturn(Optional.of(artifact));
        when(storageService.read("s3://bucket/replace")).thenReturn("payload".getBytes(StandardCharsets.UTF_8));
        when(userContext.username()).thenReturn("ops");

        service.retryParse(21L, new RetryParseRequest(3L, false, "reason"));

        verify(attemptService).nextAttempt(receipt);
        verify(workflow2Service).parseAndUpsert(eq(21L), anyString());
        verify(auditService).record(eq("W2_RETRY_PARSE"), eq(21L), isNull(), eq("reason"), eq("ops"),
                eq("corr-21"), eq(true), nullable(String.class), nullable(String.class), isNull(), isNull());
    }

    @Test
    void repairTradeTypesRejectsMissingTargetCodeForJsonPatch() {
        Workflow2OpsService service = new Workflow2OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow2Service,
                attemptService,
                new WorkflowProperties(),
                auditService,
                userContext,
                storageService,
                tradeTypeRepository,
                repairPatchRepository
        );

        assertThatThrownBy(() -> service.repairTradeTypes(new TradeTypeRepairRequest(
                RepairPatchType.JSON_PATCH,
                new com.fasterxml.jackson.databind.ObjectMapper().createArrayNode(),
                null,
                null,
                true,
                "reason"
        ))).isInstanceOf(com.modulith.workflow.platform.error.OpsException.class);
    }

    @Test
    void repairTradeTypesDryRunDoesNotPersist() {
        Workflow2OpsService service = new Workflow2OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow2Service,
                attemptService,
                new WorkflowProperties(),
                auditService,
                userContext,
                storageService,
                tradeTypeRepository,
                repairPatchRepository
        );
        var objectMapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var patch = objectMapper.createObjectNode()
                .put("code", "EQ")
                .put("description", "Equity");

        service.repairTradeTypes(new TradeTypeRepairRequest(
                RepairPatchType.REPLACE,
                patch,
                null,
                null,
                true,
                "dry-run"
        ));

        verifyNoInteractions(repairPatchRepository);
        verify(tradeTypeRepository, never()).save(any());
        verifyNoInteractions(auditService);
    }
}
