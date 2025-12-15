package com.modulith.workflow.workflows.delegate;

import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import org.activiti.engine.delegate.DelegateExecution;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SlaAlertDelegateTest {

    @Mock
    private AlertService alertService;
    @Mock
    private FileReceiptRepository fileReceiptRepository;
    @Mock
    private DelegateExecution execution;

    @InjectMocks
    private SlaAlertDelegate delegate;

    @Test
    void createsAlertAndMarksBreached() {
        FileReceipt receipt = FileReceipt.builder().id(1L).correlationId("corr").status(FileStatus.RECEIVED).build();
        when(execution.getVariable("fileId")).thenReturn(1L);
        when(fileReceiptRepository.findById(1L)).thenReturn(Optional.of(receipt));

        delegate.execute(execution);

        assertThat(receipt.getStatus()).isEqualTo(FileStatus.SLA_BREACHED);
        verify(alertService).createAlert(eq("WORKFLOW1_SLA"), any(), anyString(), eq("corr"), contains("fileId"));
    }
}
