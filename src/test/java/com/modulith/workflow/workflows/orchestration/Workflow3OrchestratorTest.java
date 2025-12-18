package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.service.Workflow3Service;
import com.modulith.workflow.workflows.service.WorkflowIngestionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class Workflow3OrchestratorTest {

    @Mock
    private FilePoller filePoller;
    @Mock
    private FileStorageStage fileStorageStage;
    @Mock
    private WorkflowIngestionService ingestionService;
    @Mock
    private Workflow3Service workflow3Service;
    @Mock
    private Workflow3SendStage workflow3SendStage;

    private Workflow3Orchestrator orchestrator;

    @BeforeEach
    void setUp() {
        WorkflowProperties props = new WorkflowProperties();
        props.getWorkflow3().setMode("push");
        orchestrator = new Workflow3Orchestrator(props, filePoller, fileStorageStage, ingestionService, workflow3Service, workflow3SendStage);
    }

    @Test
    void orchestratesParseAndSend() throws Exception {
        Path tmp = Files.createTempFile("w3-orch", ".csv");
        FileReceipt receipt = FileReceipt.builder().id(3L).fileName("f.csv").status(FileStatus.RECEIVED).build();
        when(filePoller.poll(any())).thenReturn(Optional.of(tmp));
        when(ingestionService.ingestWorkflow3(tmp)).thenReturn(receipt);

        orchestrator.runOnce();

        verify(fileStorageStage).store(receipt, tmp, "workflow3/archive");
        verify(workflow3Service).parseAndPrepare(receipt.getId(), tmp.toString());
        verify(workflow3SendStage).sendTrades(receipt.getId());
        Files.deleteIfExists(tmp);
    }

    @Test
    void pausedReceiptSkipsProcessing() throws Exception {
        Path tmp = Files.createTempFile("w3-orch", ".csv");
        FileReceipt receipt = FileReceipt.builder()
                .id(4L)
                .fileName("paused.csv")
                .status(FileStatus.STORED)
                .paused(true)
                .build();
        when(filePoller.poll(any())).thenReturn(Optional.of(tmp));
        when(ingestionService.ingestWorkflow3(tmp)).thenReturn(receipt);

        orchestrator.runOnce();

        verifyNoInteractions(workflow3Service, workflow3SendStage);
        Files.deleteIfExists(tmp);
    }
}
