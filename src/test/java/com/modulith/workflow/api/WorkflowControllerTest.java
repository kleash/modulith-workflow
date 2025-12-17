package com.modulith.workflow.api;

import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.domain.WorkflowStatusSummary;
import com.modulith.workflow.workflows.service.WorkflowMonitorService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkflowControllerTest {

    @Test
    void returnsFilesAndStatuses() {
        WorkflowMonitorService monitorService = mock(WorkflowMonitorService.class);
        FileReceipt receipt = FileReceipt.builder()
                .id(1L)
                .workflow("workflow2")
                .status(FileStatus.STORED)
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
        when(monitorService.listFiles()).thenReturn(List.of(receipt));
        when(monitorService.findFile(1L)).thenReturn(receipt);
        when(monitorService.summarize()).thenReturn(List.of(summary));

        WorkflowController controller = new WorkflowController(monitorService);

        assertThat(controller.all().getBody()).containsExactly(receipt);
        assertThat(controller.byId(1L).getBody()).isEqualTo(receipt);
        assertThat(controller.status().getBody()).containsExactly(summary);
    }
}
