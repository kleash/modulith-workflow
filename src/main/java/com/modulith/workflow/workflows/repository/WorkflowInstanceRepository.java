package com.modulith.workflow.workflows.repository;

import com.modulith.workflow.workflows.domain.WorkflowInstance;
import com.modulith.workflow.workflows.domain.WorkflowStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface WorkflowInstanceRepository extends JpaRepository<WorkflowInstance, Long> {
    Optional<WorkflowInstance> findByActivitiInstanceId(String activitiInstanceId);
    List<WorkflowInstance> findByWorkflowName(String workflowName);
    List<WorkflowInstance> findByStatus(WorkflowStatus status);
}
