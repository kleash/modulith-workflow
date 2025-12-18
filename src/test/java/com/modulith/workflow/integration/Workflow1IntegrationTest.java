package com.modulith.workflow.integration;

import com.modulith.workflow.platform.audit.ManualActionAuditRepository;
import com.modulith.workflow.sftp.SftpService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.ops.ArchiveSource;
import com.modulith.workflow.workflows.ops.RemoteOverride;
import com.modulith.workflow.workflows.ops.RetryArchiveRequest;
import com.modulith.workflow.workflows.ops.RetrySendRequest;
import com.modulith.workflow.workflows.repository.ArtifactStoreIndexRepository;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.Workflow1Service;
import com.modulith.workflow.workflows.service.WorkflowIngestionService;
import com.modulith.workflow.workflows.w1.ops.Workflow1OpsService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class Workflow1IntegrationTest {

    @Container
    static GenericContainer<?> minio = new GenericContainer<>(DockerImageName.parse("minio/minio:latest"))
            .withEnv("MINIO_ROOT_USER", "minioadmin")
            .withEnv("MINIO_ROOT_PASSWORD", "minioadmin")
            .withCommand("server /data --console-address :9001")
            .withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000).withStartupTimeout(Duration.ofSeconds(30)));

    @Container
    static GenericContainer<?> sftp = new GenericContainer<>(DockerImageName.parse("atmoz/sftp:latest"))
            .withEnv("SFTP_USERS", "fide:fide:1003::upload")
            .withExposedPorts(22);

    @DynamicPropertySource
    static void overrideProps(DynamicPropertyRegistry registry) {
        registry.add("workflow.s3.endpoint", () -> "http://" + minio.getHost() + ":" + minio.getMappedPort(9000));
        registry.add("workflow.s3.access-key", () -> "minioadmin");
        registry.add("workflow.s3.secret-key", () -> "minioadmin");
        registry.add("workflow.s3.bucket", () -> "workflow-files-w1");
        registry.add("workflow.workflow1.remote.host", sftp::getHost);
        registry.add("workflow.workflow1.remote.port", () -> sftp.getMappedPort(22));
        registry.add("workflow.workflow1.remote.user", () -> "fide");
        registry.add("workflow.workflow1.remote.password", () -> "fide");
        registry.add("workflow.workflow1.remote.path", () -> "/upload");
    }

    @Autowired
    private WorkflowIngestionService ingestionService;
    @Autowired
    private Workflow1Service workflow1Service;
    @Autowired
    private Workflow1OpsService workflow1OpsService;
    @Autowired
    private FileReceiptRepository fileReceiptRepository;
    @Autowired
    private ArtifactStoreIndexRepository artifactStoreIndexRepository;
    @Autowired
    private ManualActionAuditRepository manualActionAuditRepository;
    @Autowired
    private WorkflowProperties workflowProperties;
    @Autowired
    private SftpService sftpService;

    @Test
    void replayArchiveFromArchiveCreatesNewAttempt() throws Exception {
        Path tmp = Files.createTempFile("workflow1-it", ".txt");
        Files.writeString(tmp, "payload");

        FileReceipt receipt = ingestionService.ingestWorkflow1(tmp);
        int attemptBefore = receipt.getAttempt();
        long archiveBefore = artifactStoreIndexRepository.findByFileReceiptIdOrderByCreatedAtDesc(receipt.getId())
                .stream()
                .filter(a -> ArtifactStage.ARCHIVE.name().equals(a.getStage()))
                .count();

        workflow1OpsService.retryArchive(receipt.getId(), new RetryArchiveRequest(
                ArchiveSource.ARCHIVE, false, false, "replay"));

        FileReceipt updated = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        long archiveAfter = artifactStoreIndexRepository.findByFileReceiptIdOrderByCreatedAtDesc(receipt.getId())
                .stream()
                .filter(a -> ArtifactStage.ARCHIVE.name().equals(a.getStage()))
                .count();

        assertThat(updated.getAttempt()).isGreaterThan(attemptBefore);
        assertThat(archiveAfter).isGreaterThan(archiveBefore);
        assertThat(manualActionAuditRepository.search(receipt.getId(), "W1_RETRY_ARCHIVE", receipt.getCorrelationId()))
                .isNotEmpty();
    }

    @Test
    void sftpSendFailureThenRetrySendWithOverrideSucceeds() throws Exception {
        Path tmp = Files.createTempFile("workflow1-send", ".txt");
        Files.writeString(tmp, "payload");
        FileReceipt receipt = ingestionService.ingestWorkflow1(tmp);

        Path transformed = workflow1Service.transform(receipt, tmp);
        FileReceipt refreshed = fileReceiptRepository.findById(receipt.getId()).orElseThrow();

        WorkflowProperties.Remote badRemote = new WorkflowProperties.Remote();
        badRemote.setHost(workflowProperties.getWorkflow1().getRemote().getHost());
        badRemote.setPort(workflowProperties.getWorkflow1().getRemote().getPort());
        badRemote.setUser(workflowProperties.getWorkflow1().getRemote().getUser());
        badRemote.setPassword(workflowProperties.getWorkflow1().getRemote().getPassword());
        badRemote.setPath("/missing");

        assertThatThrownBy(() -> workflow1Service.sendToFide(refreshed, transformed, badRemote, receipt.getFileName()))
                .isInstanceOf(IllegalStateException.class);

        FileReceipt failed = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(FileStatus.FAILED);

        workflow1OpsService.retrySend(receipt.getId(), new RetrySendRequest(
                new RemoteOverride(null, null, null, null, "/upload"),
                false,
                false,
                "retry"));

        FileReceipt sent = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(sent.getStatus()).isEqualTo(FileStatus.SENT);
        assertThat(sftpService.listRemoteFiles(workflowProperties.getWorkflow1().getRemote()))
                .anyMatch(name -> name.contains(receipt.getFileName()));
        assertThat(manualActionAuditRepository.search(receipt.getId(), "W1_RETRY_SEND", receipt.getCorrelationId()))
                .isNotEmpty();
    }
}
