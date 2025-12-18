package com.modulith.workflow.workflows.w3.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.modulith.workflow.workflows.ops.ApprovalRequest;
import com.modulith.workflow.workflows.ops.RepairPatchType;

import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotEmpty;
import javax.validation.constraints.NotNull;
import java.util.List;

public record TradeRepairRequest(
        @NotEmpty List<String> tradeIds,
        @NotNull RepairPatchType patchType,
        @NotNull JsonNode patch,
        @Valid ApprovalRequest approval,
        boolean dryRun,
        @NotBlank String reason
) {
}
