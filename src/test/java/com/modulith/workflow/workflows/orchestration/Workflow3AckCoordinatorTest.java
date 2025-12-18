package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.ArtifactService;
import com.modulith.workflow.workflows.service.Workflow3ExportStage;
import com.modulith.workflow.workflows.service.Workflow3TypeRequestService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Workflow3AckCoordinatorTest {

    @Mock
    private TradeService tradeService;
    @Mock
    private TradeRecordRepository tradeRecordRepository;
    @Mock
    private FileReceiptRepository fileReceiptRepository;
    @Mock
    private Workflow3ExportStage exportStage;
    @Mock
    private Workflow3TypeRequestService typeRequestService;
    @Mock
    private AlertService alertService;
    @Mock
    private ArtifactService artifactService;

    private Workflow3AckCoordinator coordinator;

    @BeforeEach
    void setUp() {
        WorkflowProperties properties = new WorkflowProperties();
        coordinator = new Workflow3AckCoordinator(tradeService, tradeRecordRepository, fileReceiptRepository, exportStage, typeRequestService, alertService, properties, artifactService);
    }

    @Test
    void handleAckUpdatesCountersAndExports() {
        FileReceipt receipt = FileReceipt.builder()
                .id(1L)
                .recordsProcessed(1)
                .status(FileStatus.AWAITING_ACKS)
                .recordsExported(0)
                .build();
        TradeRecord record = TradeRecord.builder()
                .tradeId("T1")
                .status(TradeStatus.MUREX_ACKED)
                .fileReceipt(receipt)
                .build();

        when(tradeService.handleAck("c1", "ACK", null)).thenReturn(new TradeService.AckResult(record, true));
        when(fileReceiptRepository.findById(1L)).thenReturn(Optional.of(receipt));
        when(tradeRecordRepository.countByFileReceipt_IdAndStatusIn(eq(1L), any())).thenReturn(1L);

        coordinator.handleAck("c1", "ACK", null);

        verify(exportStage).tryExport(1L);
        verify(fileReceiptRepository).save(receipt);
    }

    @Test
    void nackCreatesAlert() {
        FileReceipt receipt = FileReceipt.builder()
                .id(2L)
                .recordsProcessed(1)
                .status(FileStatus.AWAITING_ACKS)
                .correlationId("corr-nack")
                .build();
        TradeRecord record = TradeRecord.builder()
                .tradeId("T-nack")
                .status(TradeStatus.MUREX_FAILED)
                .fileReceipt(receipt)
                .build();
        when(tradeService.handleAck("c2", "NACK", "bad")).thenReturn(new TradeService.AckResult(record, true));
        when(fileReceiptRepository.findById(2L)).thenReturn(Optional.of(receipt));
        when(tradeRecordRepository.countByFileReceipt_IdAndStatusIn(eq(2L), any())).thenReturn(0L);

        coordinator.handleAck("c2", "NACK", "bad");

        verify(alertService).createAlert(eq("WORKFLOW3_ACK_FAILED"), any(), contains("T-nack"), eq("corr-nack"), any());
    }

    @Test
    void handleAckSkipsExportWhenPaused() {
        FileReceipt receipt = FileReceipt.builder()
                .id(3L)
                .recordsProcessed(1)
                .status(FileStatus.AWAITING_ACKS)
                .paused(true)
                .build();
        TradeRecord record = TradeRecord.builder()
                .tradeId("T-paused")
                .status(TradeStatus.MUREX_ACKED)
                .fileReceipt(receipt)
                .build();
        when(tradeService.handleAck("c3", "ACK", null)).thenReturn(new TradeService.AckResult(record, true));
        when(fileReceiptRepository.findById(3L)).thenReturn(Optional.of(receipt));
        when(tradeRecordRepository.countByFileReceipt_IdAndStatusIn(eq(3L), any())).thenReturn(1L);

        coordinator.handleAck("c3", "ACK", null);

        verify(exportStage, never()).tryExport(3L);
    }
}
