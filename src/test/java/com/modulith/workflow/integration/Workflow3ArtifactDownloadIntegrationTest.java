package com.modulith.workflow.integration;

import com.modulith.workflow.platform.audit.ManualActionAuditRepository;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.ArtifactStoreIndex;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.ArtifactStoreIndexRepository;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Workflow3ArtifactDownloadIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private FileReceiptRepository fileReceiptRepository;
    @Autowired
    private ArtifactStoreIndexRepository artifactStoreIndexRepository;
    @Autowired
    private ManualActionAuditRepository manualActionAuditRepository;
    @Autowired
    private StorageService storageService;

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void downloadRecordsAuditEntry() throws Exception {
        FileReceipt receipt = fileReceiptRepository.save(FileReceipt.builder()
                .workflow("workflow3")
                .fileName("trades.csv")
                .checksum("chk-1")
                .status(FileStatus.STORED)
                .correlationId("corr-123")
                .receivedAt(Instant.now())
                .build());

        String key = storageService.buildKey("workflow3/archive", "trades.csv");
        String location = storageService.storeBytes("payload".getBytes(StandardCharsets.UTF_8), key);
        artifactStoreIndexRepository.save(ArtifactStoreIndex.builder()
                .fileReceipt(receipt)
                .stage(ArtifactStage.ARCHIVE.name())
                .attempt(1)
                .location(location)
                .contentType("text/plain")
                .sizeBytes(7L)
                .checksum("chk-archive")
                .build());

        mockMvc.perform(get("/ops/workflow3/files/{fileId}/artifacts/download", receipt.getId())
                        .param("stage", ArtifactStage.ARCHIVE.name()))
                .andExpect(status().isOk());

        var audits = manualActionAuditRepository.findByFileIdOrderByCreatedAtDesc(receipt.getId());
        assertThat(audits).isNotEmpty();
        assertThat(audits.get(0).getAction()).isEqualTo("ARTIFACT_DOWNLOADED");
    }
}
