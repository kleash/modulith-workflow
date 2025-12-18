package com.modulith.workflow.workflows.service;

import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkflowAttemptServiceTest {

    @Mock
    private FileReceiptRepository fileReceiptRepository;

    @InjectMocks
    private WorkflowAttemptService attemptService;

    @Test
    void incrementsAttemptId() {
        FileReceipt receipt = FileReceipt.builder()
                .id(10L)
                .attempt(2)
                .build();
        when(fileReceiptRepository.findById(10L)).thenReturn(Optional.of(receipt));
        when(fileReceiptRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        FileReceipt updated = attemptService.nextAttempt(10L);

        assertThat(updated.getAttempt()).isEqualTo(3);
    }
}
