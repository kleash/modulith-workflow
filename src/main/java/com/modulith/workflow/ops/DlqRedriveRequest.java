package com.modulith.workflow.ops;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;

public record DlqRedriveRequest(
        @NotNull Integer partition,
        @NotNull Long offset,
        String idempotencyKey,
        boolean dryRun,
        @NotBlank String reason
) {
}
