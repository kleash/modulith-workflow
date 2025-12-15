package com.modulith.workflow.workflows.domain;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class WorkflowStatusSummary {
    private final String workflow;
    private final long total;
    private final long completed;
    private final long pending;
    private final long failed;
    private final long slaBreached;
    private final long acked;
    private final long parsed;
    private final long ackPending;
    private final long processedRecords;
    private final long failedRecords;
}
