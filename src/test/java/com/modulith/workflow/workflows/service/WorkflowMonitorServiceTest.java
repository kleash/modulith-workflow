package com.modulith.workflow.workflows.service;

import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkflowMonitorServiceTest {

    @Mock
    private FileReceiptRepository fileReceiptRepository;

    @InjectMocks
    private WorkflowMonitorService workflowMonitorService;

    @Test
    void summarizeBuildsPerWorkflowStats() {
        FileReceipt w2Parsed = FileReceipt.builder()
                .id(1L).workflow("workflow2").status(FileStatus.PARSED).recordsProcessed(3).recordsFailed(1).build();
        FileReceipt w2Pending = FileReceipt.builder()
                .id(2L).workflow("workflow2").status(FileStatus.STORED).build();
        FileReceipt w3Ack = FileReceipt.builder()
                .id(3L).workflow("workflow3").status(FileStatus.ACKED).recordsProcessed(2).recordsFailed(0).build();
        FileReceipt w3AckPending = FileReceipt.builder()
                .id(4L).workflow("workflow3").status(FileStatus.ACK_PENDING).build();
        when(fileReceiptRepository.findAll()).thenReturn(List.of(w2Parsed, w2Pending, w3Ack, w3AckPending));

        var summaries = workflowMonitorService.summarize();

        assertThat(summaries).hasSize(2);
        var w2 = summaries.stream().filter(s -> s.getWorkflow().equals("workflow2")).findFirst().orElseThrow();
        assertThat(w2.getParsed()).isEqualTo(1);
        assertThat(w2.getPending()).isEqualTo(1);
        assertThat(w2.getProcessedRecords()).isEqualTo(3);
        assertThat(w2.getFailedRecords()).isEqualTo(1);

        var w3 = summaries.stream().filter(s -> s.getWorkflow().equals("workflow3")).findFirst().orElseThrow();
        assertThat(w3.getAcked()).isEqualTo(1);
        assertThat(w3.getAckPending()).isEqualTo(1);
        assertThat(w3.getCompleted()).isEqualTo(1);
    }

    @Test
    void findFileReturnsEntity() {
        FileReceipt receipt = FileReceipt.builder()
                .id(10L)
                .workflow("workflow2")
                .status(FileStatus.STORED)
                .build();
        when(fileReceiptRepository.findById(10L)).thenReturn(java.util.Optional.of(receipt));

        assertThat(workflowMonitorService.findFile(10L)).isEqualTo(receipt);
    }
}
