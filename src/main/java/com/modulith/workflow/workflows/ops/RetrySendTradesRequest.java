package com.modulith.workflow.workflows.ops;

import javax.validation.constraints.NotBlank;
import java.util.List;

public record RetrySendTradesRequest(
        List<String> tradeIds,
        boolean force,
        boolean dryRun,
        @NotBlank String reason
) {
}
