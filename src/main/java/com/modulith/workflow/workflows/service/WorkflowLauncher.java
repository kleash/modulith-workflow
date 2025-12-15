package com.modulith.workflow.workflows.service;

import com.modulith.workflow.workflows.domain.WorkflowInstance;
import com.modulith.workflow.workflows.domain.WorkflowStatus;
import com.modulith.workflow.workflows.repository.WorkflowInstanceRepository;
import lombok.RequiredArgsConstructor;
import org.activiti.engine.RuntimeService;
import org.activiti.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class WorkflowLauncher {

    private final RuntimeService runtimeService;
    private final WorkflowInstanceRepository workflowInstanceRepository;

    @Transactional
    public WorkflowInstance start(String processKey, String businessKey, Map<String, Object> variables) {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(processKey, businessKey, variables);
        WorkflowInstance workflowInstance = WorkflowInstance.builder()
                .workflowName(processKey)
                .businessKey(businessKey)
                .activitiInstanceId(instance.getId())
                .status(WorkflowStatus.RUNNING)
                .startedAt(Instant.now())
                .build();
        return workflowInstanceRepository.save(workflowInstance);
    }

    @Transactional
    public void markCompleted(String activitiId) {
        workflowInstanceRepository.findByActivitiInstanceId(activitiId)
                .ifPresent(instance -> {
                    instance.setStatus(WorkflowStatus.COMPLETED);
                    instance.setCompletedAt(Instant.now());
                });
    }

    @Transactional
    public void markFailed(String activitiId) {
        workflowInstanceRepository.findByActivitiInstanceId(activitiId)
                .ifPresent(instance -> instance.setStatus(WorkflowStatus.FAILED));
    }
}
