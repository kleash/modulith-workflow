package com.modulith.workflow.workflows.ops;

import javax.validation.constraints.NotBlank;

public record RetryParseRequest(
        Long replaceArtifactId,
        boolean dryRun,
        @NotBlank String reason
) {
}
