package com.modulith.workflow.workflows.w3.ops;

import com.modulith.workflow.workflows.ops.ManualAckRequest;
import com.modulith.workflow.workflows.ops.OpsActionResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;

@RestController
@RequestMapping("/ops/workflow3/acks")
@RequiredArgsConstructor
@Validated
public class Workflow3AckOpsController {

    private final Workflow3AckOpsService ackOpsService;

    @PostMapping("/manual")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse manualAck(@Valid @RequestBody ManualAckRequest request) {
        return ackOpsService.manualAck(request);
    }
}
