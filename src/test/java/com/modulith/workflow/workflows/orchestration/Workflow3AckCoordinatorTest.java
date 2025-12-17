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
import com.modulith.workflow.workflows.service.Workflow3Service;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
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
    private Workflow3Service workflow3Service;
    @Mock
    private AlertService alertService;

    private Workflow3AckCoordinator coordinator;

    @BeforeEach
    void setUp() {
        WorkflowProperties properties = new WorkflowProperties();
        coordinator = new Workflow3AckCoordinator(tradeService, tradeRecordRepository, fileReceiptRepository, workflow3Service, alertService, properties);
    }

    @Test
    void handleAckFinalizesWhenAllAcked() {
        FileReceipt receipt = FileReceipt.builder()
                .id(1L)
                .recordsProcessed(1)
                .status(FileStatus.ACK_PENDING)
                .build();
        TradeRecord record = TradeRecord.builder()
                .tradeId("T1")
                .status(TradeStatus.ACKED)
                .fileReceipt(receipt)
                .build();

        when(tradeService.handleAck("c1", "ACK", null)).thenReturn(record);
        when(fileReceiptRepository.findById(1L)).thenReturn(Optional.of(receipt));
        when(tradeRecordRepository.countByFileReceipt_IdAndStatus(1L, TradeStatus.ACKED)).thenReturn(1L);
        when(workflow3Service.buildAckPayload(1L)).thenReturn(Map.of("fileId", 1L));

        coordinator.handleAck("c1", "ACK", null);

        verify(workflow3Service).sendAckToFide(1L, Map.of("fileId", 1L));
    }
}
