package com.modulith.workflow.api;

import com.modulith.workflow.workflows.domain.WorkflowInstance;
import com.modulith.workflow.workflows.domain.WorkflowStatus;
import com.modulith.workflow.workflows.domain.WorkflowStatusSummary;
import com.modulith.workflow.workflows.service.WorkflowMonitorService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkflowControllerTest {

    @Test
    void returnsInstancesAndStatuses() {
        WorkflowMonitorService monitorService = mock(WorkflowMonitorService.class);
        WorkflowInstance instance = WorkflowInstance.builder()
                .id(1L)
                .workflowName("workflow2")
                .status(WorkflowStatus.RUNNING)
                .startedAt(Instant.now())
                .build();
        WorkflowStatusSummary summary = WorkflowStatusSummary.builder()
                .workflow("workflow2")
                .total(1)
                .completed(0)
                .pending(1)
                .failed(0)
                .parsed(0)
                .acked(0)
                .ackPending(0)
                .processedRecords(0)
                .failedRecords(0)
                .build();
        when(monitorService.listInstances()).thenReturn(List.of(instance));
        when(monitorService.findInstance(1L)).thenReturn(instance);
        when(monitorService.summarize()).thenReturn(List.of(summary));

        WorkflowController controller = new WorkflowController(monitorService);

        assertThat(controller.all().getBody()).containsExactly(instance);
        assertThat(controller.byId(1L).getBody()).isEqualTo(instance);
        assertThat(controller.status().getBody()).containsExactly(summary);
    }
}
