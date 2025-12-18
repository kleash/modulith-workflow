package com.modulith.workflow.workflows.w2.ops;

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

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = Workflow2ArtifactController.class)
@Import(SecurityConfig.class)
class Workflow2ArtifactControllerTest {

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
        FileReceipt receipt = FileReceipt.builder().id(24L).workflow("workflow2").build();
        when(fileReceiptRepository.findById(24L)).thenReturn(Optional.of(receipt));
        when(artifactService.listArtifacts(24L)).thenReturn(List.of());

        mockMvc.perform(get("/ops/workflow2/files/24/artifacts")
                        .param("stage", ArtifactStage.ARCHIVE.name()))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void listSucceedsForWriteRole() throws Exception {
        FileReceipt receipt = FileReceipt.builder().id(24L).workflow("workflow2").build();
        when(fileReceiptRepository.findById(24L)).thenReturn(Optional.of(receipt));
        when(artifactService.listArtifacts(24L)).thenReturn(List.of(
                ArtifactStoreIndex.builder()
                        .id(2L)
                        .stage(ArtifactStage.PARSED.name())
                        .attempt(1)
                        .createdAt(Instant.now())
                        .build()
        ));

        mockMvc.perform(get("/ops/workflow2/files/24/artifacts"))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void downloadReturnsArtifact() throws Exception {
        FileReceipt receipt = FileReceipt.builder()
                .id(24L)
                .workflow("workflow2")
                .attempt(2)
                .correlationId("corr-24")
                .build();
        ArtifactStoreIndex artifact = ArtifactStoreIndex.builder()
                .id(10L)
                .fileReceipt(receipt)
                .stage(ArtifactStage.PARSED.name())
                .attempt(2)
                .location("s3://bucket/parsed.csv")
                .build();
        ArtifactService.ArtifactContent content = new ArtifactService.ArtifactContent(
                "data".getBytes(StandardCharsets.UTF_8),
                "text/csv",
                "parsed.csv",
                4L
        );
        when(fileReceiptRepository.findById(24L)).thenReturn(Optional.of(receipt));
        when(artifactService.requireArtifact(24L, ArtifactStage.PARSED, null)).thenReturn(artifact);
        when(artifactService.downloadArtifact(24L, ArtifactStage.PARSED, null)).thenReturn(content);

        mockMvc.perform(get("/ops/workflow2/files/24/artifacts/download")
                        .param("stage", ArtifactStage.PARSED.name()))
                .andExpect(status().isOk());
    }
}
