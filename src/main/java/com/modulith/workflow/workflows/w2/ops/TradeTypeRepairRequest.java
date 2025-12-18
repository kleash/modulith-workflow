package com.modulith.workflow.workflows.w2.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.modulith.workflow.workflows.ops.ApprovalRequest;
import com.modulith.workflow.workflows.ops.RepairPatchType;

import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;

public record TradeTypeRepairRequest(
        @NotNull RepairPatchType patchType,
        @NotNull JsonNode patch,
        String targetCode,
        @Valid ApprovalRequest approval,
        boolean dryRun,
        @NotBlank String reason
) {
}
