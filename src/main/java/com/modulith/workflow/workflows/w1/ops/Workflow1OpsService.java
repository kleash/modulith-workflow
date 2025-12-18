package com.modulith.workflow.workflows.w1.ops;

import com.modulith.workflow.platform.audit.ManualActionAuditService;
import com.modulith.workflow.platform.error.OpsException;
import com.modulith.workflow.platform.security.UserContext;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.ArtifactStoreIndex;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.ops.ArchiveSource;
import com.modulith.workflow.workflows.ops.OpsActionResponse;
import com.modulith.workflow.workflows.ops.RemoteOverride;
import com.modulith.workflow.workflows.ops.RetryArchiveRequest;
import com.modulith.workflow.workflows.ops.RetrySendRequest;
import com.modulith.workflow.workflows.ops.RetryTransformRequest;
import com.modulith.workflow.workflows.orchestration.FileStorageStage;
import com.modulith.workflow.workflows.orchestration.Workflow1SendStage;
import com.modulith.workflow.workflows.repository.ArtifactStoreIndexRepository;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.ArtifactService;
import com.modulith.workflow.workflows.service.Workflow1Service;
import com.modulith.workflow.workflows.service.WorkflowAttemptService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class Workflow1OpsService {

    private final FileReceiptRepository fileReceiptRepository;
    private final ArtifactStoreIndexRepository artifactStoreIndexRepository;
    private final ArtifactService artifactService;
    private final FileStorageStage fileStorageStage;
    private final Workflow1Service workflow1Service;
    private final Workflow1SendStage workflow1SendStage;
    private final WorkflowAttemptService attemptService;
    private final WorkflowProperties workflowProperties;
    private final ManualActionAuditService auditService;
    private final UserContext userContext;
    private final StorageService storageService;

    @Transactional
    public OpsActionResponse retryArchive(Long fileId, RetryArchiveRequest request) {
        FileReceipt receipt = requireWorkflow(fileId);
        enforceAdminIfForce(request.force(), "W1_RETRY_ARCHIVE", receipt, request.reason(), request.dryRun());
        List<String> steps = new ArrayList<>();
        steps.add("validate source " + request.source());
        steps.add("create new attempt");
        steps.add("store archive");
        if (request.dryRun()) {
            validateArchiveSource(receipt, request.source(), request.force(), true);
            return response(receipt, request.dryRun(), "W1_RETRY_ARCHIVE", "dry-run validation ok", steps);
        }
        validateArchiveSource(receipt, request.source(), request.force(), false);
        Path sourcePath = resolveArchiveSource(receipt, request.source());
        attemptService.nextAttempt(receipt);
        fileStorageStage.store(receipt, sourcePath, "workflow1/archive");
        auditSuccess("W1_RETRY_ARCHIVE", receipt, request.reason(), "source=" + request.source(), receipt.getS3Key());
        return response(receipt, false, "W1_RETRY_ARCHIVE", "archive replayed", steps);
    }

    @Transactional
    public OpsActionResponse retryTransform(Long fileId, RetryTransformRequest request) {
        FileReceipt receipt = requireWorkflow(fileId);
        List<String> steps = List.of("validate transform eligibility", "create new attempt", "transform file");
        if (request.dryRun()) {
            validateTransformState(receipt, true);
            resolveTransformInput(receipt, request.patchArtifactId(), true);
            return response(receipt, true, "W1_RETRY_TRANSFORM", "dry-run validation ok", steps);
        }
        validateTransformState(receipt, false);
        Path input = resolveTransformInput(receipt, request.patchArtifactId(), false);
        attemptService.nextAttempt(receipt);
        workflow1Service.transform(receipt, input);
        auditSuccess("W1_RETRY_TRANSFORM", receipt, request.reason(), "input=" + input.getFileName(), receipt.getTransformedKey());
        return response(receipt, false, "W1_RETRY_TRANSFORM", "transform executed", steps);
    }

    @Transactional
    public OpsActionResponse retrySend(Long fileId, RetrySendRequest request) {
        FileReceipt receipt = requireWorkflow(fileId);
        enforceAdminIfForce(request.force(), "W1_RETRY_SEND", receipt, request.reason(), request.dryRun());
        List<String> steps = List.of("validate send eligibility", "create new attempt", "send transformed file");
        if (request.dryRun()) {
            validateSendState(receipt, request.force(), true);
            boolean exists = artifactStoreIndexRepository.findTopByFileReceiptIdAndStageOrderByAttemptDesc(
                    receipt.getId(), ArtifactStage.TRANSFORMED.name()).isPresent();
            if (!exists) {
                throw reject("W1_RETRY_SEND", receipt, "Transformed artifact missing", List.of(), true);
            }
            return response(receipt, true, "W1_RETRY_SEND", "dry-run validation ok", steps);
        }
        validateSendState(receipt, request.force(), false);
        Path transformed = artifactService.materializeArtifact(fileId, ArtifactStage.TRANSFORMED, null, "w1-transform");
        attemptService.nextAttempt(receipt);
        workflow1SendStage.send(receipt, transformed, resolveRemote(request.overrideRemote()));
        auditSuccess("W1_RETRY_SEND", receipt, request.reason(), "artifact=TRANSFORMED", receipt.getFileName());
        return response(receipt, false, "W1_RETRY_SEND", "send executed", steps);
    }

    private void validateArchiveSource(FileReceipt receipt, ArchiveSource source, boolean force, boolean dryRun) {
        if (FileStatus.SENT.equals(receipt.getStatus()) && !force) {
            throw reject("W1_RETRY_ARCHIVE", receipt, "Cannot retry archive after send without force", List.of(), dryRun);
        }
        if (source == ArchiveSource.INPUT) {
            Path inbound = Path.of(workflowProperties.getWorkflow1().getInboundPath(), receipt.getFileName());
            if (!Files.exists(inbound)) {
                throw reject("W1_RETRY_ARCHIVE", receipt, "Inbound file not found " + inbound, List.of(inbound.toString()), dryRun);
            }
        } else {
            boolean exists = artifactStoreIndexRepository.findTopByFileReceiptIdAndStageOrderByAttemptDesc(
                    receipt.getId(), ArtifactStage.ARCHIVE.name()).isPresent();
            if (!exists) {
                throw reject("W1_RETRY_ARCHIVE", receipt, "Archive artifact missing", List.of(), dryRun);
            }
        }
    }

    private void validateTransformState(FileReceipt receipt, boolean dryRun) {
        if (FileStatus.SENT.equals(receipt.getStatus())) {
            throw reject("W1_RETRY_TRANSFORM", receipt, "Cannot transform after send", List.of(), dryRun);
        }
    }

    private void validateSendState(FileReceipt receipt, boolean force, boolean dryRun) {
        if (FileStatus.SENT.equals(receipt.getStatus()) && !force) {
            throw reject("W1_RETRY_SEND", receipt, "Already sent; use force to resend", List.of(), dryRun);
        }
    }

    private Path resolveArchiveSource(FileReceipt receipt, ArchiveSource source) {
        if (source == ArchiveSource.INPUT) {
            return Path.of(workflowProperties.getWorkflow1().getInboundPath(), receipt.getFileName());
        }
        return artifactService.materializeArtifact(receipt.getId(), ArtifactStage.ARCHIVE, null, "w1-archive");
    }

    private Path resolveTransformInput(FileReceipt receipt, Long patchArtifactId, boolean dryRun) {
        if (patchArtifactId == null) {
            if (dryRun) {
                boolean exists = artifactStoreIndexRepository.findTopByFileReceiptIdAndStageOrderByAttemptDesc(
                        receipt.getId(), ArtifactStage.ARCHIVE.name()).isPresent();
                if (!exists) {
                    throw reject("W1_RETRY_TRANSFORM", receipt, "Archive artifact missing", List.of(), true);
                }
                return null;
            }
            return artifactService.materializeArtifact(receipt.getId(), ArtifactStage.ARCHIVE, null, "w1-archive");
        }
        ArtifactStoreIndex artifact = artifactStoreIndexRepository.findById(patchArtifactId)
                .orElseThrow(() -> new OpsException("ARTIFACT_NOT_FOUND", HttpStatus.NOT_FOUND,
                        "Patch artifact not found", List.of(String.valueOf(patchArtifactId))));
        if (!receipt.getId().equals(artifact.getFileReceipt().getId())) {
            throw new OpsException("ARTIFACT_MISMATCH", HttpStatus.BAD_REQUEST,
                    "Patch artifact does not belong to file " + receipt.getId(), List.of(String.valueOf(patchArtifactId)));
        }
        if (dryRun) {
            return null;
        }
        return materializeArtifact(artifact, "w1-patch");
    }

    private Path materializeArtifact(ArtifactStoreIndex artifact, String prefix) {
        try {
            byte[] data = storageService.read(artifact.getLocation());
            Path tmp = Files.createTempFile(prefix, "-" + artifact.getId());
            Files.write(tmp, data);
            return tmp;
        } catch (Exception e) {
            throw new OpsException("ARTIFACT_READ_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                    "Failed to read artifact " + artifact.getId(), List.of(e.getMessage()));
        }
    }

    private WorkflowProperties.Remote resolveRemote(RemoteOverride override) {
        WorkflowProperties.Remote base = workflowProperties.getWorkflow1().getRemote();
        if (override == null) {
            return base;
        }
        WorkflowProperties.Remote remote = new WorkflowProperties.Remote();
        remote.setHost(Optional.ofNullable(override.host()).orElse(base.getHost()));
        remote.setPort(Optional.ofNullable(override.port()).orElse(base.getPort()));
        remote.setUser(Optional.ofNullable(override.user()).orElse(base.getUser()));
        remote.setPassword(Optional.ofNullable(override.password()).orElse(base.getPassword()));
        remote.setPath(Optional.ofNullable(override.path()).orElse(base.getPath()));
        return remote;
    }

    private FileReceipt requireWorkflow(Long fileId) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new OpsException("FILE_NOT_FOUND", HttpStatus.NOT_FOUND,
                        "File receipt not found " + fileId, List.of(String.valueOf(fileId))));
        if (!"workflow1".equalsIgnoreCase(receipt.getWorkflow())) {
            throw new OpsException("WORKFLOW_MISMATCH", HttpStatus.BAD_REQUEST,
                    "File " + fileId + " is not part of workflow1", List.of());
        }
        return receipt;
    }

    private OpsActionResponse response(FileReceipt receipt, boolean dryRun, String action, String message, List<String> steps) {
        return new OpsActionResponse(receipt.getId(), receipt.getAttempt(), dryRun, action, message, steps, null);
    }

    private void enforceAdminIfForce(boolean force, String action, FileReceipt receipt, String reason, boolean dryRun) {
        if (force && !userContext.hasRole("OPS_ADMIN")) {
            if (!dryRun) {
                auditFailure(action, receipt, reason, "force requires OPS_ADMIN");
            }
            throw new OpsException("FORBIDDEN", HttpStatus.FORBIDDEN,
                    "Force operation requires OPS_ADMIN", List.of());
        }
    }

    private OpsException reject(String action, FileReceipt receipt, String message, List<String> details, boolean dryRun) {
        if (!dryRun) {
            auditFailure(action, receipt, "validation", message);
        }
        return new OpsException("INVALID_STATE", HttpStatus.BAD_REQUEST, message, details);
    }

    private void auditSuccess(String action, FileReceipt receipt, String reason, String beforeRef, String afterRef) {
        auditService.record(action, receipt.getId(), null, reason, userContext.username(),
                receipt.getCorrelationId(), true, beforeRef, afterRef, null, null);
    }

    private void auditFailure(String action, FileReceipt receipt, String reason, String detail) {
        auditService.record(action, receipt.getId(), null, reason, userContext.username(),
                receipt.getCorrelationId(), false, detail, null, null, null);
    }
}
