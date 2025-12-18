package com.modulith.workflow.workflows.ops;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;

public record RetryArchiveRequest(
        @NotNull ArchiveSource source,
        boolean force,
        boolean dryRun,
        @NotBlank String reason
) {
}
