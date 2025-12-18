package com.modulith.workflow.workflows.w2.ops;

import com.modulith.workflow.platform.security.SecurityConfig;
import com.modulith.workflow.workflows.ops.ArchiveSource;
import com.modulith.workflow.workflows.ops.OpsActionResponse;
import com.modulith.workflow.workflows.ops.RetryArchiveRequest;
import com.modulith.workflow.workflows.ops.RetryParseRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = Workflow2OpsController.class)
@Import(SecurityConfig.class)
class Workflow2OpsControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private Workflow2OpsService opsService;

    @Test
    @WithMockUser(roles = "OPS_READ")
    void retryArchiveRequiresWriteRole() throws Exception {
        mockMvc.perform(post("/ops/workflow2/files/1/retry/archive")
                        .contentType("application/json")
                        .content("{\"source\":\"ARCHIVE\",\"force\":false,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retryArchiveAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(1L, 1, true,
                "W2_RETRY_ARCHIVE", "dry-run", List.of(), null);
        when(opsService.retryArchive(1L, new RetryArchiveRequest(ArchiveSource.ARCHIVE, false, true, "test")))
                .thenReturn(response);

        mockMvc.perform(post("/ops/workflow2/files/1/retry/archive")
                        .contentType("application/json")
                        .content("{\"source\":\"ARCHIVE\",\"force\":false,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retryParseAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(1L, 1, true,
                "W2_RETRY_PARSE", "dry-run", List.of(), null);
        when(opsService.retryParse(1L, new RetryParseRequest(null, true, "test"))).thenReturn(response);

        mockMvc.perform(post("/ops/workflow2/files/1/retry/parse")
                        .contentType("application/json")
                        .content("{\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retryParseRejectsMissingReason() throws Exception {
        mockMvc.perform(post("/ops/workflow2/files/1/retry/parse")
                        .contentType("application/json")
                        .content("{\"dryRun\":true}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(opsService);
    }

    @Test
    @WithMockUser(roles = "OPS_READ")
    void repairTradeTypesRequiresWriteRole() throws Exception {
        mockMvc.perform(post("/ops/workflow2/trade-types/repair")
                        .contentType("application/json")
                        .content("{\"patchType\":\"REPLACE\",\"patch\":{\"code\":\"EQ\",\"description\":\"Equity\"},\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void repairTradeTypesAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(null, null, true,
                "W2_REPAIR_TYPE", "dry-run", List.of(), null);
        when(opsService.repairTradeTypes(any())).thenReturn(response);

        mockMvc.perform(post("/ops/workflow2/trade-types/repair")
                        .contentType("application/json")
                        .content("{\"patchType\":\"REPLACE\",\"patch\":{\"code\":\"EQ\",\"description\":\"Equity\"},\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void repairTradeTypesRejectsMissingPatchType() throws Exception {
        mockMvc.perform(post("/ops/workflow2/trade-types/repair")
                        .contentType("application/json")
                        .content("{\"patch\":{\"code\":\"EQ\",\"description\":\"Equity\"},\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(opsService);
    }
}
