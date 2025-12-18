package com.modulith.workflow.workflows.ops;

import javax.validation.constraints.NotBlank;

public record RetrySendRequest(
        RemoteOverride overrideRemote,
        boolean force,
        boolean dryRun,
        @NotBlank String reason
) {
}
