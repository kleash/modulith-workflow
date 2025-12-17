package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.fide.FideApiClient;
import com.modulith.workflow.sdw.SdwClient;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class Workflow3ServiceTest {

    @Mock
    private FileReceiptRepository fileReceiptRepository;
    @Mock
    private TradeService tradeService;
    @Mock
    private TradeRecordRepository tradeRecordRepository;
    @Mock
    private SdwClient sdwClient;
    @Mock
    private FideApiClient fideApiClient;
    @Mock
    private AlertService alertService;
    @Mock
    private StorageService storageService;

    @InjectMocks
    private Workflow3Service workflow3Service;

    @BeforeEach
    void setUp() {
        workflow3Service = new Workflow3Service(fileReceiptRepository, tradeService, tradeRecordRepository, sdwClient,
                fideApiClient, alertService, storageService);
    }

    @Test
    void sdwFailureMarksWorkflowFailed() throws Exception {
        Path tmp = Files.createTempFile("w3", ".csv");
        Files.writeString(tmp, "T1,NEW,{}");
        FileReceipt receipt = FileReceipt.builder()
                .id(1L)
                .fileName("trades.csv")
                .status(FileStatus.STORED)
                .s3Key("workflow3/raw/trades.csv")
                .correlationId("corr-1")
                .build();
        when(fileReceiptRepository.findById(1L)).thenReturn(Optional.of(receipt));
        when(fileReceiptRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(tradeService.missingTypes(Set.of("NEW"))).thenReturn(Set.of("NEW"));
        when(sdwClient.requestTradeTypes(Set.of("NEW"))).thenReturn(false);

        assertThatThrownBy(() -> workflow3Service.parseAndPrepare(1L, tmp.toString()))
                .isInstanceOf(IllegalStateException.class);

        verify(alertService).createAlert(eq("WORKFLOW3_SDW_FAIL"), any(), contains("trade types"), eq("corr-1"), any());
        assertThat(receipt.getStatus()).isEqualTo(FileStatus.FAILED);
    }

    @Test
    void sendAckToFideMarksAcked() {
        FileReceipt receipt = FileReceipt.builder()
                .id(6L)
                .fileName("trades.csv")
                .status(FileStatus.ACK_PENDING)
                .correlationId("corr-6")
                .build();
        when(fileReceiptRepository.findById(6L)).thenReturn(Optional.of(receipt));
        when(fideApiClient.sendAck(any())).thenReturn(true);

        workflow3Service.sendAckToFide(6L, new HashMap<>());

        assertThat(receipt.getStatus()).isEqualTo(FileStatus.ACKED);
        verify(fideApiClient).sendAck(any());
    }
}
