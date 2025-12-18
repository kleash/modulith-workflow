package com.modulith.workflow.workflows.w1.ops;

import com.modulith.workflow.workflows.ops.OpsActionResponse;
import com.modulith.workflow.workflows.ops.RetryArchiveRequest;
import com.modulith.workflow.workflows.ops.RetrySendRequest;
import com.modulith.workflow.workflows.ops.RetryTransformRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;

@RestController
@RequestMapping("/ops/workflow1")
@RequiredArgsConstructor
@Validated
public class Workflow1OpsController {

    private final Workflow1OpsService opsService;

    @PostMapping("/files/{fileId}/retry/archive")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse retryArchive(@PathVariable Long fileId,
                                          @Valid @RequestBody RetryArchiveRequest request) {
        return opsService.retryArchive(fileId, request);
    }

    @PostMapping("/files/{fileId}/retry/transform")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse retryTransform(@PathVariable Long fileId,
                                            @Valid @RequestBody RetryTransformRequest request) {
        return opsService.retryTransform(fileId, request);
    }

    @PostMapping("/files/{fileId}/retry/send")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse retrySend(@PathVariable Long fileId,
                                       @Valid @RequestBody RetrySendRequest request) {
        return opsService.retrySend(fileId, request);
    }
}
