package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.service.Workflow2Service;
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
class Workflow2OrchestratorTest {

    @Mock
    private FilePoller filePoller;
    @Mock
    private FileStorageStage fileStorageStage;
    @Mock
    private WorkflowIngestionService ingestionService;
    @Mock
    private Workflow2Service workflow2Service;

    private Workflow2Orchestrator orchestrator;

    @BeforeEach
    void setUp() {
        WorkflowProperties props = new WorkflowProperties();
        props.getWorkflow2().setMode("push");
        orchestrator = new Workflow2Orchestrator(props, filePoller, fileStorageStage, ingestionService, workflow2Service);
    }

    @Test
    void orchestratesStoreAndParse() throws Exception {
        Path tmp = Files.createTempFile("w2-orch", ".csv");
        FileReceipt receipt = FileReceipt.builder().id(2L).fileName("mx.csv").status(FileStatus.RECEIVED).build();
        when(filePoller.poll(any())).thenReturn(Optional.of(tmp));
        when(ingestionService.ingestWorkflow2(tmp)).thenReturn(receipt);

        orchestrator.runOnce();

        verify(fileStorageStage).store(receipt, tmp, "workflow2/archive");
        verify(workflow2Service).parseAndUpsert(receipt.getId(), tmp.toString());
        Files.deleteIfExists(tmp);
    }
}
