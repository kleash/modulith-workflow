package com.modulith.workflow.workflows.w3.ops;

import javax.validation.constraints.Min;
import javax.validation.constraints.NotBlank;

public record BackfillWaitingAcksRequest(
        @Min(1) int olderThanMinutes,
        Integer limit,
        boolean dryRun,
        @NotBlank String reason
) {
}
