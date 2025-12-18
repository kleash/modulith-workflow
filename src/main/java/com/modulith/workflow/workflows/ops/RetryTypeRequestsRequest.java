package com.modulith.workflow.workflows.ops;

import javax.validation.constraints.NotBlank;
import java.util.Set;

public record RetryTypeRequestsRequest(
        Set<String> typeCodes,
        boolean force,
        boolean dryRun,
        @NotBlank String reason
) {
}
