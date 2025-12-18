package com.modulith.workflow.workflows.w3.ops;

import com.modulith.workflow.platform.security.SecurityConfig;
import com.modulith.workflow.workflows.ops.ManualAckRequest;
import com.modulith.workflow.workflows.ops.OpsActionResponse;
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

@WebMvcTest(controllers = Workflow3AckOpsController.class)
@Import(SecurityConfig.class)
class Workflow3AckOpsControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private Workflow3AckOpsService ackOpsService;

    @Test
    @WithMockUser(roles = "OPS_READ")
    void manualAckRequiresWriteRole() throws Exception {
        mockMvc.perform(post("/ops/workflow3/acks/manual")
                        .contentType("application/json")
                        .content("{\"correlationId\":\"T1\",\"target\":\"MUREX\",\"status\":\"ACK\",\"dryRun\":true,\"force\":false,\"reason\":\"test\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void manualAckAllowsWriteRole() throws Exception {
        OpsActionResponse response = new OpsActionResponse(1L, 1, true,
                "W3_ACK_INJECTED", "dry-run", List.of(), null);
        when(ackOpsService.manualAck(new ManualAckRequest(
                "T1", "MUREX", "ACK", "manual", null, false, true, "test")))
                .thenReturn(response);

        mockMvc.perform(post("/ops/workflow3/acks/manual")
                        .contentType("application/json")
                        .content("{\"correlationId\":\"T1\",\"target\":\"MUREX\",\"status\":\"ACK\",\"message\":\"manual\",\"dryRun\":true,\"force\":false,\"reason\":\"test\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void manualAckRejectsMissingReason() throws Exception {
        mockMvc.perform(post("/ops/workflow3/acks/manual")
                        .contentType("application/json")
                        .content("{\"correlationId\":\"T1\",\"target\":\"MUREX\",\"status\":\"ACK\",\"dryRun\":true,\"force\":false}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(ackOpsService);
    }
}
