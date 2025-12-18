package com.modulith.workflow.ops;

import com.modulith.workflow.platform.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = DlqOpsController.class)
@Import(SecurityConfig.class)
class DlqOpsControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private DlqService dlqService;

    @Test
    @WithMockUser(roles = "OPS_READ")
    void inspectRequiresWriteRole() throws Exception {
        mockMvc.perform(get("/ops/dlq/dlq"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void inspectAllowsWriteRole() throws Exception {
        when(dlqService.inspect("dlq", 50)).thenReturn(java.util.List.of());

        mockMvc.perform(get("/ops/dlq/dlq"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void redriveAllowsWriteRole() throws Exception {
        DlqRedriveResponse response = new DlqRedriveResponse("dlq", 0, 10L, true,
                "DLQ_REDRIVE", "dry-run", "dlq:0:10");
        when(dlqService.redrive("dlq", new DlqRedriveRequest(0, 10L, null, true, "test")))
                .thenReturn(response);

        mockMvc.perform(post("/ops/dlq/dlq/redrive")
                        .contentType("application/json")
                        .content("{\"partition\":0,\"offset\":10,\"dryRun\":true,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void redriveRejectsMissingReason() throws Exception {
        mockMvc.perform(post("/ops/dlq/dlq/redrive")
                        .contentType("application/json")
                        .content("{\"partition\":0,\"offset\":10,\"dryRun\":true}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(dlqService);
    }
}
