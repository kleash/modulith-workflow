package com.modulith.workflow.sftp;

import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.service.WorkflowIngestionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SftpPullSchedulerTest {

    @Mock
    private WorkflowProperties workflowProperties;
    @Mock
    private SftpService sftpService;
    @Mock
    private WorkflowIngestionService ingestionService;

    @InjectMocks
    private SftpPullScheduler scheduler;

    private WorkflowProperties.WorkflowConfig workflow3Config;

    @BeforeEach
    void init() {
        workflow3Config = new WorkflowProperties.Workflow3Config();
        workflow3Config.setMode("pull");
        workflow3Config.setInboundPath("target/inbound");
        workflow3Config.getRemote().setHost("localhost");
        workflow3Config.getRemote().setPort(22);
        workflow3Config.getRemote().setUser("fide");
        workflow3Config.getRemote().setPassword("fide");
        workflow3Config.getRemote().setPath("/upload");

        WorkflowProperties.WorkflowConfig workflow2Config = new WorkflowProperties.WorkflowConfig();
        workflow2Config.setMode("push"); // skip in test
        workflow2Config.setInboundPath("target/inbound");

        when(workflowProperties.getWorkflow3()).thenReturn((WorkflowProperties.Workflow3Config) workflow3Config);
        when(workflowProperties.getWorkflow2()).thenReturn(workflow2Config);
        when(workflowProperties.getWorkflow1()).thenReturn(new WorkflowProperties.WorkflowConfig());
    }

    @Test
    void pullWorkflow3FetchesAndIngests() throws Exception {
        Path pulled = Files.createTempFile("pulled", ".csv");
        when(sftpService.listRemoteFiles(any())).thenReturn(List.of("file.csv"));
        when(sftpService.pullFile(any(), any(), any())).thenReturn(pulled);

        scheduler.pullWorkflow3();

        verify(ingestionService).ingestWorkflow3(pulled);
    }

    @Test
    void pullWorkflow2SkipsWhenNotPullMode() {
        scheduler.pullWorkflow2();

        verifyNoInteractions(sftpService);
        verifyNoInteractions(ingestionService);
    }
}
