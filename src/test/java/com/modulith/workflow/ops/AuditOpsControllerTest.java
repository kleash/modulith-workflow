package com.modulith.workflow.ops;

import com.modulith.workflow.platform.audit.ManualActionAuditRepository;
import com.modulith.workflow.platform.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AuditOpsController.class)
@Import(SecurityConfig.class)
class AuditOpsControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private ManualActionAuditRepository repository;

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void auditRequiresAdminRole() throws Exception {
        mockMvc.perform(get("/ops/audit"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "OPS_ADMIN")
    void auditAllowsAdminRole() throws Exception {
        when(repository.search(null, null, null)).thenReturn(List.of());
        mockMvc.perform(get("/ops/audit"))
                .andExpect(status().isOk());
    }
}
