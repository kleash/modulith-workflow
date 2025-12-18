package com.modulith.workflow.workflows.w3.ops;

import com.modulith.workflow.workflows.ops.OpsActionResponse;
import com.modulith.workflow.workflows.ops.RetryArchiveRequest;
import com.modulith.workflow.workflows.ops.RetryExportRequest;
import com.modulith.workflow.workflows.ops.RetryParseRequest;
import com.modulith.workflow.workflows.ops.RetrySendTradesRequest;
import com.modulith.workflow.workflows.ops.RetryTypeRequestsRequest;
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
@RequestMapping("/ops/workflow3")
@RequiredArgsConstructor
@Validated
public class Workflow3OpsController {

    private final Workflow3OpsService opsService;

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

    @PostMapping("/files/{fileId}/retry/type-requests")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse retryTypeRequests(@PathVariable Long fileId,
                                               @Valid @RequestBody RetryTypeRequestsRequest request) {
        return opsService.retryTypeRequests(fileId, request);
    }

    @PostMapping("/files/{fileId}/retry/send-trades")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse retrySendTrades(@PathVariable Long fileId,
                                             @Valid @RequestBody RetrySendTradesRequest request) {
        return opsService.retrySendTrades(fileId, request);
    }

    @PostMapping("/files/{fileId}/retry/export")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse retryExport(@PathVariable Long fileId,
                                         @Valid @RequestBody RetryExportRequest request) {
        return opsService.retryExport(fileId, request);
    }

    @PostMapping("/files/{fileId}/state/pause")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse pause(@PathVariable Long fileId,
                                   @Valid @RequestBody Workflow3StateChangeRequest request) {
        return opsService.pause(fileId, request);
    }

    @PostMapping("/files/{fileId}/state/resume")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse resume(@PathVariable Long fileId,
                                    @Valid @RequestBody Workflow3StateChangeRequest request) {
        return opsService.resume(fileId, request);
    }

    @PostMapping("/files/{fileId}/state/reset")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse reset(@PathVariable Long fileId,
                                   @Valid @RequestBody Workflow3StateChangeRequest request) {
        return opsService.reset(fileId, request);
    }

    @PostMapping("/files/{fileId}/state/ignore")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse ignore(@PathVariable Long fileId,
                                    @Valid @RequestBody Workflow3StateChangeRequest request) {
        return opsService.ignore(fileId, request);
    }

    @PostMapping("/files/{fileId}/state/force-complete")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse forceComplete(@PathVariable Long fileId,
                                           @Valid @RequestBody Workflow3StateChangeRequest request) {
        return opsService.forceComplete(fileId, request);
    }

    @PostMapping("/backfill/waiting-acks")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse backfillWaitingAcks(@Valid @RequestBody BackfillWaitingAcksRequest request) {
        return opsService.backfillWaitingAcks(request);
    }

    @PostMapping("/trades/repair")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public OpsActionResponse repairTrades(@Valid @RequestBody TradeRepairRequest request) {
        return opsService.repairTrades(request);
    }
}
