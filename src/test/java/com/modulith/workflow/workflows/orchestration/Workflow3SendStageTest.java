package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.kafka.KafkaAdapter;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Workflow3SendStageTest {

    @Mock
    private KafkaAdapter kafkaAdapter;
    @Mock
    private TradeRecordRepository tradeRecordRepository;
    @Mock
    private FileReceiptRepository fileReceiptRepository;

    private Workflow3SendStage sendStage;

    @BeforeEach
    void setUp() {
        sendStage = new Workflow3SendStage(kafkaAdapter, tradeRecordRepository, fileReceiptRepository);
    }

    @Test
    void sendsPendingTradesAndMarksAckPending() {
        FileReceipt receipt = FileReceipt.builder()
                .id(5L)
                .status(FileStatus.STORED)
                .build();
        TradeRecord acked = TradeRecord.builder().tradeId("T-1").status(TradeStatus.ACKED).build();
        TradeRecord pending = TradeRecord.builder().tradeId("T-2").status(TradeStatus.PENDING_ENRICHMENT).build();
        when(fileReceiptRepository.findById(5L)).thenReturn(Optional.of(receipt));
        when(tradeRecordRepository.findByFileReceipt_Id(5L)).thenReturn(List.of(acked, pending));

        sendStage.sendTrades(5L);

        assertThat(receipt.getStatus()).isEqualTo(FileStatus.ACK_PENDING);
        verify(kafkaAdapter).sendTrade(pending, 5L);
    }
}
