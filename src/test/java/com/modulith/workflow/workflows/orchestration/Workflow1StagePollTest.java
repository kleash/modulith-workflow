package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalTime;
import java.util.Collections;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Workflow1StagePollTest {

    @Mock
    private FilePoller filePoller;
    @Mock
    private AlertService alertService;
    @Mock
    private FileReceiptRepository fileReceiptRepository;

    private Workflow1StagePoll stagePoll;

    @BeforeEach
    void setUp() {
        WorkflowProperties properties = new WorkflowProperties();
        properties.getWorkflow1().setSlaTime(LocalTime.now().minusMinutes(1).withNano(0).toString());
        stagePoll = new Workflow1StagePoll(properties, filePoller, alertService, fileReceiptRepository);
    }

    @Test
    void triggersSlaAlertOncePerDayWhenMissing() {
        when(filePoller.poll(any())).thenReturn(Optional.empty());
        when(fileReceiptRepository.findBySourceSystemAndReceivedAtAfter(anyString(), any())).thenReturn(Collections.emptyList());

        stagePoll.poll();
        stagePoll.poll();

        verify(alertService, times(1)).createAlert(eq("WORKFLOW1_SLA"), any(), contains("No SDW file"), any(), any());
    }
}
