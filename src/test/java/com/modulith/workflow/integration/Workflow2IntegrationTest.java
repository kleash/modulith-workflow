package com.modulith.workflow.integration;

import com.modulith.workflow.platform.audit.ManualActionAuditRepository;
import com.modulith.workflow.trade.repository.TradeTypeRepository;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.RepairPatch;
import com.modulith.workflow.workflows.repository.ArtifactStoreIndexRepository;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.Workflow2Service;
import com.modulith.workflow.workflows.service.WorkflowIngestionService;
import com.modulith.workflow.workflows.w2.ops.Workflow2OpsService;
import com.modulith.workflow.workflows.ops.RetryParseRequest;
import com.modulith.workflow.workflows.ops.RepairPatchType;
import com.modulith.workflow.workflows.repository.RepairPatchRepository;
import com.modulith.workflow.workflows.w2.ops.TradeTypeRepairRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.containers.wait.strategy.Wait;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class Workflow2IntegrationTest {

    @Container
    static GenericContainer<?> minio = new GenericContainer<>(DockerImageName.parse("minio/minio:latest"))
            .withEnv("MINIO_ROOT_USER", "minioadmin")
            .withEnv("MINIO_ROOT_PASSWORD", "minioadmin")
            .withCommand("server /data --console-address :9001")
            .withExposedPorts(9000)
            .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000).withStartupTimeout(Duration.ofSeconds(30)));

    @DynamicPropertySource
    static void overrideProps(DynamicPropertyRegistry registry) {
        registry.add("workflow.s3.endpoint", () -> "http://" + minio.getHost() + ":" + minio.getMappedPort(9000));
        registry.add("workflow.s3.access-key", () -> "minioadmin");
        registry.add("workflow.s3.secret-key", () -> "minioadmin");
        registry.add("workflow.s3.bucket", () -> "workflow-files-int");
    }

    @Autowired
    private WorkflowIngestionService ingestionService;
    @Autowired
    private FileReceiptRepository fileReceiptRepository;
    @Autowired
    private TradeTypeRepository tradeTypeRepository;
    @Autowired
    private Workflow2Service workflow2Service;
    @Autowired
    private ArtifactStoreIndexRepository artifactStoreIndexRepository;
    @Autowired
    private StorageService storageService;
    @Autowired
    private Workflow2OpsService workflow2OpsService;
    @Autowired
    private RepairPatchRepository repairPatchRepository;
    @Autowired
    private ManualActionAuditRepository manualActionAuditRepository;

    @Test
    void workflow2ParsesAndUpsertsTradeTypesEndToEnd() throws Exception {
        Path tmp = Files.createTempFile("workflow2-int", ".csv");
        Files.writeString(tmp, "EQ,Equity\nFUT,Future");

        FileReceipt receipt = ingestionService.ingestWorkflow2(tmp);
        workflow2Service.parseAndUpsert(receipt.getId(), tmp.toString());

        FileReceipt updated = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(FileStatus.PARSED);
        assertThat(updated.getRecordsProcessed()).isEqualTo(2);
        assertThat(updated.getS3Key()).isNotBlank();
        assertThat(tradeTypeRepository.findByCode("EQ")).isPresent();
        assertThat(tradeTypeRepository.findByCode("FUT")).isPresent();

        var artifacts = artifactStoreIndexRepository.findByFileReceiptIdOrderByCreatedAtDesc(receipt.getId());
        assertThat(artifacts).anyMatch(a -> ArtifactStage.ARCHIVE.name().equals(a.getStage()));
        assertThat(artifacts).anyMatch(a -> ArtifactStage.PARSED.name().equals(a.getStage()));
        var archive = artifacts.stream()
                .filter(a -> ArtifactStage.ARCHIVE.name().equals(a.getStage()))
                .findFirst()
                .orElseThrow();
        assertThat(storageService.read(archive.getLocation())).isNotEmpty();
    }

    @Test
    void retryParseFromArchiveReplaysSuccessfully() throws Exception {
        Path tmp = Files.createTempFile("workflow2-retry", ".csv");
        Files.writeString(tmp, "FX,Forex\nEQ,Equity");

        FileReceipt receipt = ingestionService.ingestWorkflow2(tmp);
        workflow2Service.parseAndUpsert(receipt.getId(), tmp.toString());

        FileReceipt before = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        workflow2OpsService.retryParse(receipt.getId(), new RetryParseRequest(null, false, "retry-parse"));

        FileReceipt updated = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(updated.getAttempt()).isGreaterThan(before.getAttempt());
        assertThat(updated.getStatus()).isEqualTo(FileStatus.PARSED);
    }

    @Test
    void repairTradeTypeAndRetryParse() throws Exception {
        Path tmp = Files.createTempFile("workflow2-repair", ".csv");
        Files.writeString(tmp, "EQ,Equity\nBADROW");

        FileReceipt receipt = ingestionService.ingestWorkflow2(tmp);
        workflow2Service.parseAndUpsert(receipt.getId(), tmp.toString());
        FileReceipt before = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(before.getRecordsFailed()).isGreaterThan(0);
        assertThat(before.getError()).isNotBlank();

        var patch = new com.fasterxml.jackson.databind.ObjectMapper()
                .createObjectNode()
                .put("code", "BAD")
                .put("description", "Backfilled");
        workflow2OpsService.repairTradeTypes(new TradeTypeRepairRequest(
                RepairPatchType.REPLACE,
                patch,
                null,
                null,
                false,
                "repair"
        ));

        assertThat(tradeTypeRepository.findByCode("BAD")).isPresent();
        List<RepairPatch> patches = repairPatchRepository.findByScopeAndTargetIdOrderByAppliedAtDesc("TRADE_TYPE", "BAD");
        assertThat(patches).isNotEmpty();
        assertThat(manualActionAuditRepository.search(null, "W2_REPAIR_TYPE", "BAD")).isNotEmpty();

        workflow2OpsService.retryParse(receipt.getId(), new RetryParseRequest(null, false, "reparse"));

        FileReceipt updated = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(updated.getAttempt()).isGreaterThan(before.getAttempt());
    }

}
