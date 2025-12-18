package com.modulith.workflow.workflows.w3.ops;

import com.modulith.workflow.workflows.ops.ApprovalRequest;

import javax.validation.Valid;
import javax.validation.constraints.NotBlank;

public record Workflow3StateChangeRequest(
        boolean dryRun,
        @NotBlank String reason,
        @Valid ApprovalRequest approval
) {
}
