package com.modulith.workflow.integration;

import com.modulith.workflow.trade.repository.TradeTypeRepository;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.WorkflowIngestionService;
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

    @Test
    void workflow2ParsesAndUpsertsTradeTypesEndToEnd() throws Exception {
        Path tmp = Files.createTempFile("workflow2-int", ".csv");
        Files.writeString(tmp, "EQ,Equity\nFUT,Future");

        FileReceipt receipt = ingestionService.ingestWorkflow2(tmp);
        waitForStatus(receipt.getId(), FileStatus.PARSED);

        FileReceipt updated = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(FileStatus.PARSED);
        assertThat(updated.getRecordsProcessed()).isEqualTo(2);
        assertThat(updated.getS3Key()).isNotBlank();
        assertThat(tradeTypeRepository.findByCode("EQ")).isPresent();
        assertThat(tradeTypeRepository.findByCode("FUT")).isPresent();
    }

    private void waitForStatus(Long fileId, FileStatus expected) throws InterruptedException {
        int attempts = 0;
        while (attempts < 10) {
            FileReceipt receipt = fileReceiptRepository.findById(fileId).orElseThrow();
            if (expected.equals(receipt.getStatus())) {
                return;
            }
            Thread.sleep(300);
            attempts++;
        }
        throw new IllegalStateException("FileReceipt did not reach status " + expected);
    }
}
