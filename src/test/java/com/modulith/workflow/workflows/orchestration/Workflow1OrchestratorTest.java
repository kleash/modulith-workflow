package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.service.Workflow1Service;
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
class Workflow1OrchestratorTest {

    @Mock
    private Workflow1StagePoll stagePoll;
    @Mock
    private WorkflowIngestionService ingestionService;
    @Mock
    private FileStorageStage fileStorageStage;
    @Mock
    private Workflow1Service workflow1Service;
    @Mock
    private Workflow1SendStage workflow1SendStage;

    private Workflow1Orchestrator orchestrator;

    @BeforeEach
    void setUp() {
        WorkflowProperties properties = new WorkflowProperties();
        orchestrator = new Workflow1Orchestrator(stagePoll, ingestionService, fileStorageStage, workflow1Service, workflow1SendStage, properties);
    }

    @Test
    void processesInboundFileThroughStages() throws Exception {
        Path tmp = Files.createTempFile("w1-orch", ".txt");
        FileReceipt receipt = FileReceipt.builder()
                .id(1L)
                .fileName("file.txt")
                .status(FileStatus.RECEIVED)
                .build();
        when(stagePoll.poll()).thenReturn(Optional.of(tmp));
        when(ingestionService.ingestWorkflow1(tmp)).thenReturn(receipt);
        when(workflow1Service.transform(receipt, tmp)).thenReturn(tmp);

        orchestrator.runOnce();

        verify(fileStorageStage).store(receipt, tmp, "workflow1/archive");
        verify(workflow1Service).transform(receipt, tmp);
        verify(workflow1SendStage).send(eq(receipt), eq(tmp), any());
        Files.deleteIfExists(tmp);
    }
}
