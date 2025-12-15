package com.modulith.workflow.workflows.domain;

import lombok.*;

import javax.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "workflow_instance", indexes = {
        @Index(name = "idx_workflow_name", columnList = "workflowName")
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowInstance {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String workflowName;
    private String activitiInstanceId;
    private String businessKey;

    @Enumerated(EnumType.STRING)
    private WorkflowStatus status;

    private Instant startedAt;
    private Instant completedAt;
    private Instant slaDueAt;
}
