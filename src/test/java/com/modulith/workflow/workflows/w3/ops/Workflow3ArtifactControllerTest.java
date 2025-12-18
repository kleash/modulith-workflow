package com.modulith.workflow.workflows.w3.ops;

import com.modulith.workflow.platform.audit.ManualActionAuditService;
import com.modulith.workflow.platform.security.SecurityConfig;
import com.modulith.workflow.platform.security.UserContext;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.ArtifactStoreIndex;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.ArtifactService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = Workflow3ArtifactController.class)
@Import(SecurityConfig.class)
class Workflow3ArtifactControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private FileReceiptRepository fileReceiptRepository;
    @MockBean
    private ArtifactService artifactService;
    @MockBean
    private ManualActionAuditService auditService;
    @MockBean
    private UserContext userContext;

    @Test
    @WithMockUser(roles = "OPS_READ")
    void listRequiresWriteRole() throws Exception {
        FileReceipt receipt = FileReceipt.builder().id(42L).workflow("workflow3").build();
        when(fileReceiptRepository.findById(42L)).thenReturn(Optional.of(receipt));
        when(artifactService.listArtifacts(42L)).thenReturn(List.of());

        mockMvc.perform(get("/ops/workflow3/files/42/artifacts")
                        .param("stage", ArtifactStage.ARCHIVE.name()))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void listSucceedsForWriteRole() throws Exception {
        FileReceipt receipt = FileReceipt.builder().id(42L).workflow("workflow3").build();
        when(fileReceiptRepository.findById(42L)).thenReturn(Optional.of(receipt));
        when(artifactService.listArtifacts(42L)).thenReturn(List.of(
                ArtifactStoreIndex.builder()
                        .id(1L)
                        .stage(ArtifactStage.ARCHIVE.name())
                        .attempt(1)
                        .createdAt(Instant.now())
                        .build()
        ));

        mockMvc.perform(get("/ops/workflow3/files/42/artifacts")
                        .param("stage", ArtifactStage.ARCHIVE.name()))
                .andExpect(status().isOk());
    }
}
