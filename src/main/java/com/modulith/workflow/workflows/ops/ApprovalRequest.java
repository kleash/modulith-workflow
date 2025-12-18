package com.modulith.workflow.workflows.ops;

import javax.validation.constraints.NotBlank;

public record ApprovalRequest(
        @NotBlank String actor,
        String note
) {
}
