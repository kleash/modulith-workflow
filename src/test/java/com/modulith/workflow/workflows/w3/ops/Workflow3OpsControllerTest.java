package com.modulith.workflow.workflows.w3.ops;

import com.modulith.workflow.platform.security.SecurityConfig;
import com.modulith.workflow.workflows.ops.ArchiveSource;
import com.modulith.workflow.workflows.ops.OpsActionResponse;
import com.modulith.workflow.workflows.ops.RetryArchiveRequest;
import com.modulith.workflow.workflows.ops.RetryExportRequest;
import com.modulith.workflow.workflows.ops.RetryParseRequest;
import com.modulith.workflow.workflows.ops.RetrySendTradesRequest;
import com.modulith.workflow.workflows.ops.RetryTypeRequestsRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = Workflow3OpsController.class)
@Import(SecurityConfig.class)
class Workflow3OpsControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private Workflow3OpsService opsService;

    @Test
    @WithMockUser(roles = "OPS_READ")
    void retryArchiveRequiresWriteRole() throws Exception {
        mockMvc.perform(post("/ops/workflow3/files/1/retry/archive")
                        .contentType("application/json")
                        .content("{\"source\":\"ARCHIVE\",\"force\":false,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retryArchiveAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(1L, 1, true,
                "W3_RETRY_ARCHIVE", "dry-run", List.of(), null);
        when(opsService.retryArchive(1L, new RetryArchiveRequest(ArchiveSource.ARCHIVE, false, true, "test")))
                .thenReturn(response);

        mockMvc.perform(post("/ops/workflow3/files/1/retry/archive")
                        .contentType("application/json")
                        .content("{\"source\":\"ARCHIVE\",\"force\":false,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retryParseAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(1L, 1, true,
                "W3_RETRY_PARSE", "dry-run", List.of(), null);
        when(opsService.retryParse(1L, new RetryParseRequest(null, true, "test"))).thenReturn(response);

        mockMvc.perform(post("/ops/workflow3/files/1/retry/parse")
                        .contentType("application/json")
                        .content("{\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retryTypeRequestsAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(1L, 1, true,
                "W3_RESUBMIT_TYPE", "dry-run", List.of(), null);
        when(opsService.retryTypeRequests(1L, new RetryTypeRequestsRequest(java.util.Set.of("EQ"), false, true, "test")))
                .thenReturn(response);

        mockMvc.perform(post("/ops/workflow3/files/1/retry/type-requests")
                        .contentType("application/json")
                        .content("{\"typeCodes\":[\"EQ\"],\"force\":false,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retrySendTradesAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(1L, 1, true,
                "W3_RETRY_SEND", "dry-run", List.of(), null);
        when(opsService.retrySendTrades(1L, new RetrySendTradesRequest(List.of("T1"), false, true, "test")))
                .thenReturn(response);

        mockMvc.perform(post("/ops/workflow3/files/1/retry/send-trades")
                        .contentType("application/json")
                        .content("{\"tradeIds\":[\"T1\"],\"force\":false,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retryExportAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(1L, 1, true,
                "W3_RETRY_EXPORT", "dry-run", List.of(), null);
        when(opsService.retryExport(1L, new RetryExportRequest(false, true, "test"))).thenReturn(response);

        mockMvc.perform(post("/ops/workflow3/files/1/retry/export")
                        .contentType("application/json")
                        .content("{\"force\":false,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_READ")
    void pauseRequiresWriteRole() throws Exception {
        mockMvc.perform(post("/ops/workflow3/files/1/state/pause")
                        .contentType("application/json")
                        .content("{\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void pauseAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(1L, 1, true,
                "W3_STATE_CHANGED", "dry-run", List.of(), null);
        when(opsService.pause(eq(1L), any())).thenReturn(response);

        mockMvc.perform(post("/ops/workflow3/files/1/state/pause")
                        .contentType("application/json")
                        .content("{\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void pauseRejectsMissingReason() throws Exception {
        mockMvc.perform(post("/ops/workflow3/files/1/state/pause")
                        .contentType("application/json")
                        .content("{\"dryRun\":true}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(opsService);
    }

    @Test
    @WithMockUser(roles = "OPS_READ")
    void backfillRequiresWriteRole() throws Exception {
        mockMvc.perform(post("/ops/workflow3/backfill/waiting-acks")
                        .contentType("application/json")
                        .content("{\"olderThanMinutes\":5,\"limit\":10,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void backfillAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(null, null, true,
                "W3_BACKFILL_ACKS", "dry-run", List.of(), null);
        when(opsService.backfillWaitingAcks(any())).thenReturn(response);

        mockMvc.perform(post("/ops/workflow3/backfill/waiting-acks")
                        .contentType("application/json")
                        .content("{\"olderThanMinutes\":5,\"limit\":10,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void backfillRejectsInvalidOlderThanMinutes() throws Exception {
        mockMvc.perform(post("/ops/workflow3/backfill/waiting-acks")
                        .contentType("application/json")
                        .content("{\"olderThanMinutes\":0,\"limit\":10,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(opsService);
    }

    @Test
    @WithMockUser(roles = "OPS_READ")
    void repairTradesRequiresWriteRole() throws Exception {
        mockMvc.perform(post("/ops/workflow3/trades/repair")
                        .contentType("application/json")
                        .content("{\"tradeIds\":[\"T1\"],\"patchType\":\"REPLACE\",\"patch\":{\"status\":\"TYPE_READY\"},\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void repairTradesAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(null, null, true,
                "W3_REPAIR_TRADE", "dry-run", List.of(), null);
        when(opsService.repairTrades(any())).thenReturn(response);

        mockMvc.perform(post("/ops/workflow3/trades/repair")
                        .contentType("application/json")
                        .content("{\"tradeIds\":[\"T1\"],\"patchType\":\"REPLACE\",\"patch\":{\"status\":\"TYPE_READY\"},\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }
}
