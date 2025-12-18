package com.modulith.workflow.workflows.w2.ops;

import com.modulith.workflow.workflows.ops.OpsActionResponse;
import com.modulith.workflow.workflows.ops.RetryArchiveRequest;
import com.modulith.workflow.workflows.ops.RetryParseRequest;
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
@RequestMapping("/ops/workflow2")
@RequiredArgsConstructor
@Validated
public class Workflow2OpsController {

    private final Workflow2OpsService opsService;

    @PostMapping("/files/{fileId}/retry/archive")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse retryArchive(@PathVariable Long fileId,
                                          @Valid @RequestBody RetryArchiveRequest request) {
        return opsService.retryArchive(fileId, request);
    }

    @PostMapping("/files/{fileId}/retry/parse")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse retryParse(@PathVariable Long fileId,
                                        @Valid @RequestBody RetryParseRequest request) {
        return opsService.retryParse(fileId, request);
    }

    @PostMapping("/trade-types/repair")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse repairTradeTypes(@Valid @RequestBody TradeTypeRepairRequest request) {
        return opsService.repairTradeTypes(request);
    }
}
