package com.modulith.workflow.workflows.ops;

import com.fasterxml.jackson.databind.JsonNode;

import javax.validation.constraints.NotBlank;

public record ManualAckRequest(
        @NotBlank String correlationId,
        @NotBlank String target,
        @NotBlank String status,
        String message,
        JsonNode payload,
        boolean force,
        boolean dryRun,
        @NotBlank String reason
) {
}
