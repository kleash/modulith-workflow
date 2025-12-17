package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.service.Workflow1Service;
import lombok.RequiredArgsConstructor;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

@Component
@RequiredArgsConstructor
public class Workflow1SendStage {

    private final Workflow1Service workflow1Service;

    @Retryable(maxAttempts = 3, backoff = @Backoff(delay = 1000, multiplier = 2))
    public void send(FileReceipt receipt, Path transformedLocalPath, WorkflowProperties.Remote remote) {
        workflow1Service.sendToFide(receipt, transformedLocalPath, remote, receipt.getFileName());
    }
}
