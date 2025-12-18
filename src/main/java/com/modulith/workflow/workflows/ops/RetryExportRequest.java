package com.modulith.workflow.workflows.ops;

import javax.validation.constraints.NotBlank;

public record RetryExportRequest(
        boolean force,
        boolean dryRun,
        @NotBlank String reason
) {
}
