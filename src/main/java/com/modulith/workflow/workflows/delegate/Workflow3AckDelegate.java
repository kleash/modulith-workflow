package com.modulith.workflow.workflows.delegate;

import com.modulith.workflow.workflows.service.Workflow3Service;
import lombok.RequiredArgsConstructor;
import org.activiti.engine.delegate.DelegateExecution;
import org.activiti.engine.delegate.JavaDelegate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component("workflow3AckDelegate")
@RequiredArgsConstructor
public class Workflow3AckDelegate implements JavaDelegate {

    private static final Logger log = LoggerFactory.getLogger(Workflow3AckDelegate.class);
    private final Workflow3Service workflow3Service;

    @Override
    public void execute(DelegateExecution execution) {
        try {
            Long fileId = ((Number) execution.getVariable("fileId")).longValue();
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> payload =
                    (java.util.Map<String, Object>) execution.getVariable("ackPayload");
            if (payload == null) {
                payload = java.util.Map.of("fileId", fileId, "tradeAcks", java.util.List.of());
            }
            workflow3Service.sendAckToFide(fileId, payload, execution.getProcessInstanceId());
            log.info("Sent ack to Fide for file {}", execution.getVariable("fileId"));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to ack Fide", e);
        }
    }
}
