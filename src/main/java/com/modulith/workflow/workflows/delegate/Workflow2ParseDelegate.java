package com.modulith.workflow.workflows.delegate;

import com.modulith.workflow.workflows.service.Workflow2Service;
import lombok.RequiredArgsConstructor;
import org.activiti.engine.delegate.DelegateExecution;
import org.activiti.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component("workflow2ParseDelegate")
@RequiredArgsConstructor
public class Workflow2ParseDelegate implements JavaDelegate {

    private static final Logger log = LoggerFactory.getLogger(Workflow2ParseDelegate.class);
    private final Workflow2Service workflow2Service;

    @Override
    public void execute(DelegateExecution execution) {
        String localPath = (String) execution.getVariable("localPath");
        Long fileId = ((Number) execution.getVariable("fileId")).longValue();
        try {
            workflow2Service.parseAndUpsert(fileId, localPath, execution.getProcessInstanceId());
            log.info("Workflow2 parse delegate completed for file {}", fileId);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse trade types", e);
        }
    }
}
