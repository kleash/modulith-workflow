package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.platform.util.ChecksumService;
import com.modulith.workflow.sftp.SftpService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class Workflow3ExportStageTest {

    @Mock
    private FileReceiptRepository fileReceiptRepository;
    @Mock
    private TradeRecordRepository tradeRecordRepository;
    @Mock
    private TradeService tradeService;
    @Mock
    private WorkflowProperties workflowProperties;
    @Mock
    private SftpService sftpService;
    @Mock
    private AlertService alertService;
    @Mock
    private StorageService storageService;
    @Mock
    private ArtifactService artifactService;
    @Spy
    private ChecksumService checksumService;

    private Workflow3ExportStage exportStage;
    private WorkflowProperties.Workflow3Config workflow3Config;

    @BeforeEach
    void setup() {
        workflow3Config = new WorkflowProperties.Workflow3Config();
        workflow3Config.setOutboundPath(Path.of("target/out").toString());
        workflow3Config.setExportCutoffSeconds(0);
        WorkflowProperties.Remote remote = new WorkflowProperties.Remote();
        remote.setHost("localhost");
        remote.setPath("/export");
        workflow3Config.setExportRemote(remote);
        when(workflowProperties.getWorkflow3()).thenReturn(workflow3Config);
        exportStage = new Workflow3ExportStage(fileReceiptRepository, tradeRecordRepository, tradeService, workflowProperties, sftpService, alertService, storageService, artifactService, checksumService);
    }

    @Test
    void exportsOnlyUnexportedAckedTradesAndIsIdempotent() {
        FileReceipt receipt = FileReceipt.builder()
                .id(1L)
                .recordsProcessed(2)
                .recordsExported(0)
                .status(FileStatus.AWAITING_ACKS)
                .build();
        TradeRecord acked1 = TradeRecord.builder().tradeId("T1").status(TradeStatus.MUREX_ACKED).ackedAt(Instant.now()).build();
        TradeRecord acked2 = TradeRecord.builder().tradeId("T2").status(TradeStatus.MUREX_ACKED).ackedAt(Instant.now()).build();
        when(fileReceiptRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(receipt));
        when(tradeRecordRepository.findByFileReceipt_IdAndStatusIn(eq(1L), any())).thenReturn(List.of(acked1, acked2));
        when(tradeRecordRepository.countByFileReceipt_IdAndStatusIn(eq(1L), any())).thenReturn(2L);
        doAnswer(invocation -> {
            List<TradeRecord> trades = invocation.getArgument(0);
            trades.forEach(t -> t.setExportedAt(Instant.now()));
            return null;
        }).when(tradeService).markExported(anyList(), anyString());

        exportStage.tryExport(1L);
        exportStage.tryExport(1L); // second call should not double-export

        ArgumentCaptor<List<TradeRecord>> captor = ArgumentCaptor.forClass(List.class);
        verify(tradeService, atLeastOnce()).markExported(captor.capture(), anyString());
        // first invocation only should have both trades
        assertThat(captor.getAllValues().get(0)).containsExactlyInAnyOrder(acked1, acked2);
        assertThat(receipt.getRecordsExported()).isEqualTo(2);
        assertThat(receipt.getStatus()).isEqualTo(FileStatus.EXPORTED);
    }
}
