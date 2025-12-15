package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class Workflow2ServiceTest {

    @Mock
    private TradeService tradeService;
    @Mock
    private FileReceiptRepository fileReceiptRepository;
    @Mock
    private StorageService storageService;
    @Mock
    private AlertService alertService;
    @Mock
    private WorkflowLauncher workflowLauncher;

    @InjectMocks
    private Workflow2Service workflow2Service;

    @Test
    void parsesAndUpsertsTradeTypes() throws Exception {
        Path tmp = Files.createTempFile("w2", ".csv");
        Files.writeString(tmp, "EQ,Equity\nFUT,Future");
        FileReceipt receipt = FileReceipt.builder()
                .id(1L)
                .fileName("mx.csv")
                .status(FileStatus.STORED)
                .recordsProcessed(0)
                .recordsFailed(0)
                .s3Key("workflow2/raw/mx.csv")
                .build();
        when(fileReceiptRepository.findById(1L)).thenReturn(Optional.of(receipt));
        when(fileReceiptRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        workflow2Service.parseAndUpsert(1L, tmp.toString(), "proc-1");

        assertThat(receipt.getStatus()).isEqualTo(FileStatus.PARSED);
        assertThat(receipt.getRecordsProcessed()).isEqualTo(2);
        verify(tradeService).upsertTradeTypes(any());
        verify(alertService, never()).createAlert(any(), any(), any(), any(), any());
    }

    @Test
    void skipsWhenAlreadyParsed() {
        FileReceipt receipt = FileReceipt.builder()
                .id(2L)
                .status(FileStatus.PARSED)
                .build();
        when(fileReceiptRepository.findById(2L)).thenReturn(Optional.of(receipt));

        workflow2Service.parseAndUpsert(2L, "ignored", "proc-2");

        verifyNoInteractions(tradeService);
        verify(fileReceiptRepository, never()).save(any());
        verify(workflowLauncher).markCompleted("proc-2");
    }

    @Test
    void raisesAlertOnPartialFailures() throws Exception {
        Path tmp = Files.createTempFile("w2-fail", ".csv");
        Files.writeString(tmp, "EQ,Equity\nBADLINE");
        FileReceipt receipt = FileReceipt.builder()
                .id(3L)
                .fileName("mx.csv")
                .status(FileStatus.STORED)
                .recordsProcessed(0)
                .recordsFailed(0)
                .s3Key("workflow2/raw/mx.csv")
                .correlationId("corr-3")
                .build();
        when(fileReceiptRepository.findById(3L)).thenReturn(Optional.of(receipt));
        when(fileReceiptRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        workflow2Service.parseAndUpsert(3L, tmp.toString(), "proc-3");

        assertThat(receipt.getRecordsFailed()).isEqualTo(1);
        assertThat(receipt.getStatus()).isEqualTo(FileStatus.PARSED);
        verify(alertService).createAlert(eq("WORKFLOW2_PARSE_PARTIAL"), any(), any(), eq("corr-3"), any());
    }
}
