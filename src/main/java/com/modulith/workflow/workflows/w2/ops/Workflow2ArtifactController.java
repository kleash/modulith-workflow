package com.modulith.workflow.workflows.w2.ops;

import com.modulith.workflow.platform.audit.ManualActionAuditService;
import com.modulith.workflow.platform.security.UserContext;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.ArtifactStoreIndex;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.ops.ArtifactSummary;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.ArtifactService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/ops/workflow2/files/{fileId}/artifacts")
@RequiredArgsConstructor
public class Workflow2ArtifactController {

    private final FileReceiptRepository fileReceiptRepository;
    private final ArtifactService artifactService;
    private final ManualActionAuditService auditService;
    private final UserContext userContext;

    @GetMapping
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public ResponseEntity<List<ArtifactSummary>> list(@PathVariable Long fileId,
                                                      @RequestParam(value = "stage", required = false) ArtifactStage stage) {
        FileReceipt receipt = requireWorkflow(fileId, "workflow2");
        List<ArtifactSummary> summaries = artifactService.listArtifacts(fileId).stream()
                .filter(artifact -> stage == null || stage.name().equalsIgnoreCase(artifact.getStage()))
                .map(this::toSummary)
                .toList();
        return ResponseEntity.ok(summaries);
    }

    @GetMapping("/download")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public ResponseEntity<byte[]> download(@PathVariable Long fileId,
                                           @RequestParam("stage") ArtifactStage stage,
                                           @RequestParam(value = "attempt", required = false) Integer attempt) {
        FileReceipt receipt = requireWorkflow(fileId, "workflow2");
        ArtifactStoreIndex artifact = artifactService.requireArtifact(fileId, stage, attempt);
        ArtifactService.ArtifactContent content = artifactService.downloadArtifact(fileId, stage, attempt);
        int auditAttempt = Optional.ofNullable(attempt).orElse(Optional.ofNullable(receipt.getAttempt()).orElse(1));
        auditService.record(
                "ARTIFACT_DOWNLOADED",
                receipt.getId(),
                null,
                "stage=" + stage + ",attempt=" + auditAttempt,
                userContext.username(),
                receipt.getCorrelationId(),
                true,
                artifact.getLocation(),
                null,
                null,
                null);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + content.fileName() + "\"")
                .contentType(MediaType.parseMediaType(content.contentType()))
                .body(content.data());
    }

    private ArtifactSummary toSummary(ArtifactStoreIndex artifact) {
        return new ArtifactSummary(
                artifact.getId(),
                artifact.getStage(),
                artifact.getAttempt(),
                artifact.getContentType(),
                artifact.getSizeBytes(),
                artifact.getChecksum(),
                artifact.getLocation(),
                artifact.getCreatedAt()
        );
    }

    private FileReceipt requireWorkflow(Long fileId, String workflow) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new IllegalArgumentException("File receipt not found " + fileId));
        if (!workflow.equalsIgnoreCase(receipt.getWorkflow())) {
            throw new IllegalArgumentException("File " + fileId + " is not part of " + workflow);
        }
        return receipt;
    }
}
