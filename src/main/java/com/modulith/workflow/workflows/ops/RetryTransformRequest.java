package com.modulith.workflow.workflows.ops;

import javax.validation.constraints.NotBlank;

public record RetryTransformRequest(
        Long patchArtifactId,
        boolean dryRun,
        @NotBlank String reason
) {
}
