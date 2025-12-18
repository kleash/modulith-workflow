package com.modulith.workflow.workflows.w1.ops;

import com.modulith.workflow.platform.security.SecurityConfig;
import com.modulith.workflow.workflows.ops.OpsActionResponse;
import com.modulith.workflow.workflows.ops.RemoteOverride;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = Workflow1OpsController.class)
@Import(SecurityConfig.class)
class Workflow1OpsControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private Workflow1OpsService opsService;

    @Test
    @WithMockUser(roles = "OPS_READ")
    void retryArchiveRequiresWriteRole() throws Exception {
        mockMvc.perform(post("/ops/workflow1/files/1/retry/archive")
                        .contentType("application/json")
                        .content("{\"source\":\"ARCHIVE\",\"force\":false,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retryArchiveAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(1L, 1, true,
                "W1_RETRY_ARCHIVE", "dry-run", List.of(), null);
        when(opsService.retryArchive(1L, new com.modulith.workflow.workflows.ops.RetryArchiveRequest(
                com.modulith.workflow.workflows.ops.ArchiveSource.ARCHIVE, false, true, "test")))
                .thenReturn(response);

        mockMvc.perform(post("/ops/workflow1/files/1/retry/archive")
                        .contentType("application/json")
                        .content("{\"source\":\"ARCHIVE\",\"force\":false,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retryArchiveRejectsMissingReason() throws Exception {
        mockMvc.perform(post("/ops/workflow1/files/1/retry/archive")
                        .contentType("application/json")
                        .content("{\"source\":\"ARCHIVE\",\"force\":false,\"dryRun\":true}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(opsService);
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retryTransformAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(1L, 1, true,
                "W1_RETRY_TRANSFORM", "dry-run", List.of(), null);
        when(opsService.retryTransform(1L, new com.modulith.workflow.workflows.ops.RetryTransformRequest(
                null, true, "test"))).thenReturn(response);

        mockMvc.perform(post("/ops/workflow1/files/1/retry/transform")
                        .contentType("application/json")
                        .content("{\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retryTransformRejectsMissingReason() throws Exception {
        mockMvc.perform(post("/ops/workflow1/files/1/retry/transform")
                        .contentType("application/json")
                        .content("{\"dryRun\":true}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(opsService);
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retrySendAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(1L, 1, true,
                "W1_RETRY_SEND", "dry-run", List.of(), null);
        RemoteOverride override = new RemoteOverride("host", 2222, "user", "pass", "/out");
        when(opsService.retrySend(1L, new com.modulith.workflow.workflows.ops.RetrySendRequest(
                override, false, true, "test"))).thenReturn(response);

        mockMvc.perform(post("/ops/workflow1/files/1/retry/send")
                        .contentType("application/json")
                        .content("{\"overrideRemote\":{\"host\":\"host\",\"port\":2222,\"user\":\"user\",\"password\":\"pass\",\"path\":\"/out\"},\"force\":false,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void retrySendRejectsMissingReason() throws Exception {
        mockMvc.perform(post("/ops/workflow1/files/1/retry/send")
                        .contentType("application/json")
                        .content("{\"overrideRemote\":{\"host\":\"host\",\"port\":2222,\"user\":\"user\",\"password\":\"pass\",\"path\":\"/out\"},\"force\":false,\"dryRun\":true}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(opsService);
    }
}
