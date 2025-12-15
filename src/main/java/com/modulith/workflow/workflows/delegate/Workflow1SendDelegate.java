package com.modulith.workflow.workflows.delegate;

import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.Workflow1Service;
import com.modulith.workflow.workflows.service.WorkflowLauncher;
import lombok.RequiredArgsConstructor;
import org.activiti.engine.delegate.DelegateExecution;
import org.activiti.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.nio.file.Paths;

@Component("workflow1SendDelegate")
@RequiredArgsConstructor
public class Workflow1SendDelegate implements JavaDelegate {

    private static final Logger log = LoggerFactory.getLogger(Workflow1SendDelegate.class);
    private final WorkflowProperties properties;
    private final FileReceiptRepository fileReceiptRepository;
    private final Workflow1Service workflow1Service;
    private final WorkflowLauncher workflowLauncher;

    @Override
    public void execute(DelegateExecution execution) {
        Long fileId = (Long) execution.getVariable("fileId");
        FileReceipt receipt = fileReceiptRepository.findById(fileId).orElseThrow();
        String transformedLocal = (String) execution.getVariable("transformedLocalPath");
        Path path = Paths.get(transformedLocal);
        WorkflowProperties.Remote remote = properties.getWorkflow1().getRemote();
        String remoteName = receipt.getFileName();
        workflow1Service.sendToFide(receipt, path, remote, remoteName);
        workflowLauncher.markCompleted(execution.getProcessInstanceId());
        log.info("Workflow1 send delegate completed for file {}", receipt.getFileName());
    }
}
