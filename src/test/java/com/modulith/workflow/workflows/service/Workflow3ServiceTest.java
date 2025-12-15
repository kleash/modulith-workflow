package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.fide.FideApiClient;
import com.modulith.workflow.kafka.KafkaAdapter;
import com.modulith.workflow.sdw.SdwClient;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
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
    private KafkaAdapter kafkaAdapter;
    @Mock
    private SdwClient sdwClient;
    @Mock
    private FideApiClient fideApiClient;
    @Mock
    private WorkflowLauncher workflowLauncher;
    @Mock
    private AlertService alertService;
    @Mock
    private StorageService storageService;

    private WorkflowProperties workflowProperties;

    @InjectMocks
    private Workflow3Service workflow3Service;

    @BeforeEach
    void setUp() {
        workflowProperties = new WorkflowProperties();
        workflowProperties.getWorkflow3().setAckTimeoutSeconds(1);
        workflow3Service = new Workflow3Service(fileReceiptRepository, tradeService, kafkaAdapter, sdwClient,
                fideApiClient, workflowLauncher, alertService, storageService, workflowProperties);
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

        assertThatThrownBy(() -> workflow3Service.processTrades(1L, tmp.toString(), "pi-1"))
                .isInstanceOf(IllegalStateException.class);

        verify(alertService).createAlert(eq("WORKFLOW3_SDW_FAIL"), any(), contains("trade types"), eq("corr-1"), any());
        verify(workflowLauncher).markFailed("pi-1");
        assertThat(receipt.getStatus()).isEqualTo(FileStatus.FAILED);
    }

    @Test
    void ackTimeoutRaisesAlertAndFails() throws Exception {
        Path tmp = Files.createTempFile("w3-timeout", ".csv");
        Files.writeString(tmp, "T1,EQ,{}");
        FileReceipt receipt = FileReceipt.builder()
                .id(2L)
                .fileName("trades.csv")
                .status(FileStatus.STORED)
                .s3Key("workflow3/raw/trades.csv")
                .correlationId("corr-2")
                .build();
        when(fileReceiptRepository.findById(2L)).thenReturn(Optional.of(receipt));
        when(fileReceiptRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(tradeService.missingTypes(anySet())).thenReturn(Set.of());
        TradeRecord record = TradeRecord.builder()
                .tradeId("T1")
                .typeCode("EQ")
                .status(TradeStatus.SENT)
                .mxCorrelationId("T1")
                .build();
        when(tradeService.createTradeRecord(anyString(), anyString(), anyString(), any())).thenReturn(record);
        when(tradeService.findByCorrelationIds(any())).thenReturn(List.of(record));

        assertThatThrownBy(() -> workflow3Service.processTrades(2L, tmp.toString(), "pi-2"))
                .isInstanceOf(IllegalStateException.class);

        verify(alertService).createAlert(eq("WORKFLOW3_ACK_TIMEOUT"), any(), contains("Timed out"), eq("corr-2"), any());
        verify(workflowLauncher, atLeastOnce()).markFailed("pi-2");
        assertThat(receipt.getStatus()).isEqualTo(FileStatus.FAILED);
    }
}
