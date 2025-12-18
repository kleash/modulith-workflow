package com.modulith.workflow.workflows.w3.ops;

import com.modulith.workflow.platform.audit.ManualActionAuditService;
import com.modulith.workflow.platform.security.UserContext;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.ArtifactStoreIndex;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.ops.ArchiveSource;
import com.modulith.workflow.workflows.ops.OpsActionResponse;
import com.modulith.workflow.workflows.ops.RepairPatchType;
import com.modulith.workflow.workflows.ops.RetryArchiveRequest;
import com.modulith.workflow.workflows.ops.RetryExportRequest;
import com.modulith.workflow.workflows.ops.RetryParseRequest;
import com.modulith.workflow.workflows.ops.RetrySendTradesRequest;
import com.modulith.workflow.workflows.ops.RetryTypeRequestsRequest;
import com.modulith.workflow.workflows.orchestration.FileStorageStage;
import com.modulith.workflow.workflows.orchestration.Workflow3SendStage;
import com.modulith.workflow.workflows.repository.ArtifactStoreIndexRepository;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.repository.RepairPatchRepository;
import com.modulith.workflow.workflows.service.ArtifactService;
import com.modulith.workflow.workflows.service.Workflow3ExportStage;
import com.modulith.workflow.workflows.service.Workflow3Service;
import com.modulith.workflow.workflows.service.Workflow3TypeRequestService;
import com.modulith.workflow.workflows.service.WorkflowAttemptService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class Workflow3OpsServiceTest {

    @Mock
    private FileReceiptRepository fileReceiptRepository;
    @Mock
    private ArtifactStoreIndexRepository artifactStoreIndexRepository;
    @Mock
    private ArtifactService artifactService;
    @Mock
    private FileStorageStage fileStorageStage;
    @Mock
    private Workflow3Service workflow3Service;
    @Mock
    private Workflow3TypeRequestService typeRequestService;
    @Mock
    private Workflow3SendStage workflow3SendStage;
    @Mock
    private Workflow3ExportStage workflow3ExportStage;
    @Mock
    private WorkflowAttemptService attemptService;
    @Mock
    private TradeRecordRepository tradeRecordRepository;
    @Mock
    private TradeService tradeService;
    @Mock
    private ManualActionAuditService auditService;
    @Mock
    private UserContext userContext;
    @Mock
    private StorageService storageService;
    @Mock
    private RepairPatchRepository repairPatchRepository;
    @Mock
    private TransactionTemplate transactionTemplate;

    @TempDir
    Path tempDir;

    @Test
    void retrySendTradesResetsFailuresAndDispatches() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(11L)
                .workflow("workflow3")
                .status(FileStatus.TRADES_READY)
                .build();
        TradeRecord failed = TradeRecord.builder()
                .tradeId("T1")
                .status(TradeStatus.MUREX_FAILED)
                .lastError("fail")
                .build();
        when(fileReceiptRepository.findById(11L)).thenReturn(Optional.of(receipt));
        when(tradeRecordRepository.findByFileReceipt_Id(11L)).thenReturn(List.of(failed));
        when(userContext.hasRole("OPS_ADMIN")).thenReturn(true);

        service.retrySendTrades(11L, new RetrySendTradesRequest(List.of("T1"), true, false, "retry"));

        assertThat(failed.getStatus()).isEqualTo(TradeStatus.TYPE_READY);
        verify(attemptService).nextAttempt(receipt);
        verify(workflow3SendStage).sendTrades(11L, List.of(failed));
    }

    @Test
    void retryTypeRequestsDryRunSkipsDispatch() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(22L)
                .workflow("workflow3")
                .status(FileStatus.TRADES_READY)
                .build();
        TradeRecord pending = TradeRecord.builder()
                .tradeId("T2")
                .status(TradeStatus.TYPE_PENDING)
                .typeCode("EQ")
                .build();
        when(fileReceiptRepository.findById(22L)).thenReturn(Optional.of(receipt));
        when(tradeRecordRepository.findByFileReceipt_Id(22L)).thenReturn(List.of(pending));

        service.retryTypeRequests(22L, new RetryTypeRequestsRequest(null, false, true, "dry-run"));

        verifyNoInteractions(typeRequestService);
    }

    @Test
    void retryExportRejectsAlreadyExported() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(33L)
                .workflow("workflow3")
                .status(FileStatus.EXPORTED)
                .build();
        when(fileReceiptRepository.findById(33L)).thenReturn(Optional.of(receipt));

        assertThatThrownBy(() -> service.retryExport(33L, new RetryExportRequest(false, true, "dry-run")))
                .isInstanceOf(com.modulith.workflow.platform.error.OpsException.class);
    }

    @Test
    void retryArchiveFromInputStoresAndAudits() throws Exception {
        WorkflowProperties properties = new WorkflowProperties();
        properties.getWorkflow3().setInboundPath(tempDir.toString());
        Path inbound = tempDir.resolve("w3.dat");
        Files.write(inbound, "data".getBytes(StandardCharsets.UTF_8));
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                properties,
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(40L)
                .workflow("workflow3")
                .fileName("w3.dat")
                .status(FileStatus.RECEIVED)
                .correlationId("corr-40")
                .build();
        when(fileReceiptRepository.findById(40L)).thenReturn(Optional.of(receipt));
        when(userContext.username()).thenReturn("ops");

        service.retryArchive(40L, new RetryArchiveRequest(ArchiveSource.INPUT, false, false, "reason"));

        verify(fileStorageStage).store(receipt, inbound, "workflow3/archive");
        verify(attemptService).nextAttempt(receipt);
        verify(auditService).record(eq("W3_RETRY_ARCHIVE"), eq(40L), isNull(), eq("reason"), eq("ops"),
                eq("corr-40"), eq(true), nullable(String.class), nullable(String.class), isNull(), isNull());
    }

    @Test
    void retryParseWithReplaceArtifactReadsStorage() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(41L)
                .workflow("workflow3")
                .status(FileStatus.RECEIVED)
                .correlationId("corr-41")
                .build();
        ArtifactStoreIndex artifact = ArtifactStoreIndex.builder()
                .id(7L)
                .fileReceipt(receipt)
                .location("s3://bucket/replace")
                .build();
        when(fileReceiptRepository.findById(41L)).thenReturn(Optional.of(receipt));
        when(artifactStoreIndexRepository.findById(7L)).thenReturn(Optional.of(artifact));
        when(storageService.read("s3://bucket/replace")).thenReturn("payload".getBytes(StandardCharsets.UTF_8));
        when(userContext.username()).thenReturn("ops");

        service.retryParse(41L, new RetryParseRequest(7L, false, "reason"));

        verify(attemptService).nextAttempt(receipt);
        verify(workflow3Service).parseAndPrepare(eq(41L), anyString());
        verify(auditService).record(eq("W3_RETRY_PARSE"), eq(41L), isNull(), eq("reason"), eq("ops"),
                eq("corr-41"), eq(true), nullable(String.class), nullable(String.class), isNull(), isNull());
    }

    @Test
    void retryTypeRequestsDispatchesProvidedCodes() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(42L)
                .workflow("workflow3")
                .status(FileStatus.TRADES_READY)
                .correlationId("corr-42")
                .build();
        when(fileReceiptRepository.findById(42L)).thenReturn(Optional.of(receipt));
        when(userContext.username()).thenReturn("ops");

        service.retryTypeRequests(42L, new RetryTypeRequestsRequest(Set.of("EQ"), false, false, "reason"));

        verify(attemptService).nextAttempt(receipt);
        verify(typeRequestService).requestMissingTypes(Set.of("EQ"), receipt);
        verify(auditService).record(eq("W3_RESUBMIT_TYPE"), eq(42L), isNull(), eq("reason"), eq("ops"),
                eq("corr-42"), eq(true), nullable(String.class), nullable(String.class), isNull(), isNull());
    }

    @Test
    void retrySendTradesSelectsReadyOrFailed() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(43L)
                .workflow("workflow3")
                .status(FileStatus.TRADES_READY)
                .correlationId("corr-43")
                .build();
        TradeRecord ready = TradeRecord.builder()
                .tradeId("T1")
                .status(TradeStatus.TYPE_READY)
                .build();
        TradeRecord pending = TradeRecord.builder()
                .tradeId("T2")
                .status(TradeStatus.TYPE_PENDING)
                .build();
        TradeRecord failed = TradeRecord.builder()
                .tradeId("T3")
                .status(TradeStatus.MUREX_FAILED)
                .build();
        when(fileReceiptRepository.findById(43L)).thenReturn(Optional.of(receipt));
        when(tradeRecordRepository.findByFileReceipt_Id(43L)).thenReturn(List.of(ready, pending, failed));
        when(userContext.username()).thenReturn("ops");

        service.retrySendTrades(43L, new RetrySendTradesRequest(null, false, false, "reason"));

        verify(attemptService).nextAttempt(receipt);
        verify(workflow3SendStage).sendTrades(43L, List.of(ready, failed));
        verify(auditService).record(eq("W3_RETRY_SEND"), eq(43L), isNull(), eq("reason"), eq("ops"),
                eq("corr-43"), eq(true), nullable(String.class), nullable(String.class), isNull(), isNull());
    }

    @Test
    void retryExportExecutes() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(44L)
                .workflow("workflow3")
                .status(FileStatus.EXPORT_PENDING)
                .correlationId("corr-44")
                .build();
        when(fileReceiptRepository.findById(44L)).thenReturn(Optional.of(receipt));
        when(userContext.username()).thenReturn("ops");

        service.retryExport(44L, new RetryExportRequest(false, false, "reason"));

        verify(attemptService).nextAttempt(receipt);
        verify(workflow3ExportStage).tryExport(44L);
        verify(auditService).record(eq("W3_RETRY_EXPORT"), eq(44L), isNull(), eq("reason"), eq("ops"),
                eq("corr-44"), eq(true), nullable(String.class), nullable(String.class), isNull(), isNull());
    }

    @Test
    void repairTradesRejectsInvalidStatus() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(50L)
                .workflow("workflow3")
                .status(FileStatus.TRADES_READY)
                .correlationId("corr-50")
                .build();
        TradeRecord record = TradeRecord.builder()
                .id(500L)
                .tradeId("TR1")
                .typeCode("EQ")
                .status(TradeStatus.TYPE_READY)
                .fileReceipt(receipt)
                .build();
        when(tradeRecordRepository.findByTradeIdIn(List.of("TR1"))).thenReturn(List.of(record));

        var patch = new com.fasterxml.jackson.databind.ObjectMapper()
                .createObjectNode()
                .put("status", "NOPE");

        assertThatThrownBy(() -> service.repairTrades(new TradeRepairRequest(
                List.of("TR1"),
                RepairPatchType.REPLACE,
                patch,
                null,
                true,
                "reason"
        ))).isInstanceOf(com.modulith.workflow.platform.error.OpsException.class);
    }

    @Test
    void repairTradesDryRunDoesNotPersist() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(51L)
                .workflow("workflow3")
                .status(FileStatus.TRADES_READY)
                .correlationId("corr-51")
                .build();
        TradeRecord record = TradeRecord.builder()
                .id(510L)
                .tradeId("TR2")
                .typeCode("EQ")
                .status(TradeStatus.TYPE_READY)
                .fileReceipt(receipt)
                .build();
        when(tradeRecordRepository.findByTradeIdIn(List.of("TR2"))).thenReturn(List.of(record));

        var patch = new com.fasterxml.jackson.databind.ObjectMapper()
                .createObjectNode()
                .put("status", "TYPE_READY");

        service.repairTrades(new TradeRepairRequest(
                List.of("TR2"),
                RepairPatchType.REPLACE,
                patch,
                null,
                true,
                "dry-run"
        ));

        verify(tradeRecordRepository, never()).save(any());
        verifyNoInteractions(repairPatchRepository);
        verifyNoInteractions(auditService);
    }

    @Test
    void pauseUpdatesStateAndAudits() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(60L)
                .workflow("workflow3")
                .status(FileStatus.AWAITING_ACKS)
                .correlationId("corr-60")
                .build();
        when(fileReceiptRepository.findById(60L)).thenReturn(Optional.of(receipt));
        when(fileReceiptRepository.save(receipt)).thenReturn(receipt);
        when(userContext.username()).thenReturn("ops");

        service.pause(60L, new Workflow3StateChangeRequest(false, "reason", null));

        assertThat(receipt.isPaused()).isTrue();
        verify(auditService).record(eq("W3_STATE_CHANGED"), eq(60L), isNull(), eq("reason"), eq("ops"),
                eq("corr-60"), eq(true), anyString(), anyString(), isNull(), isNull());
    }

    @Test
    void resumeRejectsWhenNotPaused() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(61L)
                .workflow("workflow3")
                .status(FileStatus.AWAITING_ACKS)
                .correlationId("corr-61")
                .build();
        when(fileReceiptRepository.findById(61L)).thenReturn(Optional.of(receipt));
        when(userContext.username()).thenReturn("ops");

        assertThatThrownBy(() -> service.resume(61L, new Workflow3StateChangeRequest(false, "reason", null)))
                .isInstanceOf(com.modulith.workflow.platform.error.OpsException.class);

        verify(auditService).record(eq("W3_STATE_CHANGED"), eq(61L), isNull(), eq("reason"), eq("ops"),
                eq("corr-61"), eq(false), eq("Not paused"), isNull(), isNull(), isNull());
    }

    @Test
    void ignoreRequiresAdminRole() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(62L)
                .workflow("workflow3")
                .status(FileStatus.AWAITING_ACKS)
                .correlationId("corr-62")
                .build();
        when(fileReceiptRepository.findById(62L)).thenReturn(Optional.of(receipt));
        when(userContext.username()).thenReturn("ops");
        when(userContext.hasRole("OPS_ADMIN")).thenReturn(false);

        assertThatThrownBy(() -> service.ignore(62L, new Workflow3StateChangeRequest(false, "reason", null)))
                .isInstanceOf(com.modulith.workflow.platform.error.OpsException.class);

        verify(auditService).record(eq("W3_STATE_CHANGED"), eq(62L), isNull(), eq("reason"), eq("ops"),
                eq("corr-62"), eq(false), eq("admin required"), eq("IGNORE"), isNull(), isNull());
    }

    @Test
    void pauseRejectsWhenIgnored() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(63L)
                .workflow("workflow3")
                .status(FileStatus.AWAITING_ACKS)
                .ignored(true)
                .correlationId("corr-63")
                .build();
        when(fileReceiptRepository.findById(63L)).thenReturn(Optional.of(receipt));
        when(userContext.username()).thenReturn("ops");

        assertThatThrownBy(() -> service.pause(63L, new Workflow3StateChangeRequest(false, "reason", null)))
                .isInstanceOf(com.modulith.workflow.platform.error.OpsException.class);
    }

    @Test
    void forceCompleteRejectsWhenAlreadyForceCompleted() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(64L)
                .workflow("workflow3")
                .status(FileStatus.EXPORTED)
                .forceComplete(true)
                .correlationId("corr-64")
                .build();
        when(fileReceiptRepository.findById(64L)).thenReturn(Optional.of(receipt));
        when(userContext.username()).thenReturn("ops");
        when(userContext.hasRole("OPS_ADMIN")).thenReturn(true);

        assertThatThrownBy(() -> service.forceComplete(64L, new Workflow3StateChangeRequest(false, "reason", null)))
                .isInstanceOf(com.modulith.workflow.platform.error.OpsException.class);
    }

    @Test
    void backfillDryRunReturnsLimitedPreview() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt first = FileReceipt.builder()
                .id(70L)
                .workflow("workflow3")
                .status(FileStatus.AWAITING_ACKS)
                .updatedAt(Instant.now().minusSeconds(600))
                .build();
        FileReceipt second = FileReceipt.builder()
                .id(71L)
                .workflow("workflow3")
                .status(FileStatus.PARTIAL_EXPORTED)
                .updatedAt(Instant.now().minusSeconds(700))
                .build();
        when(fileReceiptRepository.findByWorkflowAndStatusInAndUpdatedAtBeforeOrderByUpdatedAtAsc(eq("workflow3"), any(), any()))
                .thenReturn(List.of(first, second));

        OpsActionResponse response = service.backfillWaitingAcks(new BackfillWaitingAcksRequest(5, 1, true, "reason"));

        assertThat(response.dryRun()).isTrue();
        Map<String, Object> details = response.details();
        assertThat(details).isNotNull();
        List<?> candidates = (List<?>) details.get("candidates");
        assertThat(candidates).hasSize(1);
        verifyNoInteractions(workflow3SendStage, workflow3ExportStage);
    }

    @Test
    void backfillClaimsAndResendsTrades() {
        Workflow3OpsService service = new Workflow3OpsService(
                fileReceiptRepository,
                artifactStoreIndexRepository,
                artifactService,
                fileStorageStage,
                workflow3Service,
                typeRequestService,
                workflow3SendStage,
                workflow3ExportStage,
                attemptService,
                new WorkflowProperties(),
                tradeRecordRepository,
                tradeService,
                auditService,
                userContext,
                storageService,
                repairPatchRepository,
                transactionTemplate
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(72L)
                .workflow("workflow3")
                .status(FileStatus.AWAITING_ACKS)
                .correlationId("corr-72")
                .updatedAt(Instant.now().minusSeconds(4000))
                .build();
        when(fileReceiptRepository.findByWorkflowAndStatusInAndUpdatedAtBeforeOrderByUpdatedAtAsc(eq("workflow3"), any(), any()))
                .thenReturn(List.of(receipt));
        when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<FileReceipt> callback = invocation.getArgument(0);
            return callback.doInTransaction(new SimpleTransactionStatus());
        });
        when(fileReceiptRepository.findByIdForUpdate(72L)).thenReturn(Optional.of(receipt));
        when(fileReceiptRepository.save(receipt)).thenReturn(receipt);
        TradeRecord trade = TradeRecord.builder()
                .tradeId("T1")
                .status(TradeStatus.SENT_MUREX)
                .build();
        when(tradeRecordRepository.findByFileReceipt_IdAndStatusIn(eq(72L), any()))
                .thenReturn(List.of(trade));
        when(userContext.username()).thenReturn("ops");

        OpsActionResponse response = service.backfillWaitingAcks(new BackfillWaitingAcksRequest(10, null, false, "backfill"));

        assertThat(response.dryRun()).isFalse();
        verify(workflow3SendStage).sendTrades(72L, List.of(trade));
        verify(workflow3ExportStage).tryExport(72L);
        verify(auditService).record(eq("W3_BACKFILL_ACKS"), eq(72L), isNull(), eq("backfill"), eq("ops"),
                eq("corr-72"), eq(true), anyString(), anyString(), isNull(), isNull());
    }
}
