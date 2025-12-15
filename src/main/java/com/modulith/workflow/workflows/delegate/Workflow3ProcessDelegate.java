package com.modulith.workflow.workflows.delegate;

import com.modulith.workflow.workflows.service.Workflow3Service;
import lombok.RequiredArgsConstructor;
import org.activiti.engine.delegate.DelegateExecution;
import org.activiti.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component("workflow3ProcessDelegate")
@RequiredArgsConstructor
public class Workflow3ProcessDelegate implements JavaDelegate {

    private static final Logger log = LoggerFactory.getLogger(Workflow3ProcessDelegate.class);
    private final Workflow3Service workflow3Service;

    @Override
    public void execute(DelegateExecution execution) {
        String localPath = (String) execution.getVariable("localPath");
        Long fileId = ((Number) execution.getVariable("fileId")).longValue();
        try {
            var ackPayload = workflow3Service.processTrades(fileId, localPath, execution.getProcessInstanceId());
            execution.setVariable("ackPayload", ackPayload);
            log.info("Workflow3 process delegate completed for file {}", fileId);
        } catch (Exception e) {
            throw new IllegalStateException("Failed processing workflow3 trades", e);
        }
    }
}
