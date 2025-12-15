package com.modulith.workflow.workflows.delegate;

import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.Workflow1Service;
import lombok.RequiredArgsConstructor;
import org.activiti.engine.delegate.DelegateExecution;
import org.activiti.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.nio.file.Paths;

@Component("workflow1TransformDelegate")
@RequiredArgsConstructor
public class Workflow1TransformDelegate implements JavaDelegate {

    private static final Logger log = LoggerFactory.getLogger(Workflow1TransformDelegate.class);
    private final FileReceiptRepository fileReceiptRepository;
    private final Workflow1Service workflow1Service;

    @Override
    public void execute(DelegateExecution execution) {
        Long fileId = (Long) execution.getVariable("fileId");
        String localPath = (String) execution.getVariable("localPath");
        FileReceipt receipt = fileReceiptRepository.findById(fileId).orElseThrow();
        Path transformed = workflow1Service.transform(receipt, Paths.get(localPath));
        execution.setVariable("transformedLocalPath", transformed.toString());
        log.info("Workflow1 transform delegate completed for file {}", receipt.getFileName());
    }
}
