package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.service.TradeService;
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
    private AlertService alertService;
    @Mock
    private StorageService storageService;
    @Mock
    private Workflow3TypeRequestService typeRequestService;
    @Mock
    private ArtifactService artifactService;

    @InjectMocks
    private Workflow3Service workflow3Service;

    @BeforeEach
    void setUp() {
        workflow3Service = new Workflow3Service(fileReceiptRepository, tradeService, alertService, storageService, typeRequestService, artifactService);
    }

    @Test
    void parseCreatesTradesAndRequestsMissingTypes() throws Exception {
        Path tmp = Files.createTempFile("w3", ".csv");
        Files.writeString(tmp, "T1,EQ,{}\nT2,FX,{}");
        FileReceipt receipt = FileReceipt.builder()
                .id(1L)
                .fileName("trades.csv")
                .status(FileStatus.STORED)
                .s3Key("workflow3/archive/trades.csv")
                .correlationId("corr-1")
                .build();
        when(fileReceiptRepository.findById(1L)).thenReturn(Optional.of(receipt));
        when(fileReceiptRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(tradeService.missingTypes(Set.of("EQ", "FX"))).thenReturn(Set.of("FX"));
        when(typeRequestService.requestMissingTypes(Set.of("FX"), receipt)).thenReturn(java.util.Map.of("FX", "req-1"));

        TradeRecord rec1 = TradeRecord.builder().tradeId("T1").build();
        TradeRecord rec2 = TradeRecord.builder().tradeId("T2").build();
        when(tradeService.createTradeRecord(eq("T1"), eq("EQ"), anyString(), eq(receipt), eq(true), isNull()))
                .thenReturn(rec1);
        when(tradeService.createTradeRecord(eq("T2"), eq("FX"), anyString(), eq(receipt), eq(false), eq("req-1")))
                .thenReturn(rec2);

        var result = workflow3Service.parseAndPrepare(1L, tmp.toString());

        assertThat(result).containsExactlyInAnyOrder(rec1, rec2);
        assertThat(receipt.getStatus()).isEqualTo(FileStatus.TRADES_READY);
        verify(typeRequestService).requestMissingTypes(Set.of("FX"), receipt);
    }

    @Test
    void parseFailureCreatesAlert() throws Exception {
        Path tmp = Files.createTempFile("w3", ".csv");
        Files.writeString(tmp, "");
        FileReceipt receipt = FileReceipt.builder()
                .id(1L)
                .fileName("trades.csv")
                .status(FileStatus.STORED)
                .s3Key("workflow3/archive/trades.csv")
                .correlationId("corr-1")
                .build();
        when(fileReceiptRepository.findById(1L)).thenReturn(Optional.of(receipt));
        when(fileReceiptRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertThatThrownBy(() -> workflow3Service.parseAndPrepare(1L, tmp.toString()))
                .isInstanceOf(IllegalStateException.class);

        verify(alertService).createAlert(eq("WORKFLOW3_PROCESS_FAIL"), any(), contains("No valid trades"), eq("corr-1"), any());
        assertThat(receipt.getStatus()).isEqualTo(FileStatus.FAILED);
    }
}
