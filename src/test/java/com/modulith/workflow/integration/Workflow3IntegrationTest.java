package com.modulith.workflow.integration;

import com.modulith.workflow.kafka.KafkaTopicsProperties;
import com.modulith.workflow.sftp.SftpService;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.WorkflowIngestionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.containers.wait.strategy.Wait;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class Workflow3IntegrationTest {

    private static final Path INBOUND_DIR = Path.of("target/it/workflow3/inbound");

    @Container
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.5.0"));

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
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("workflow.s3.endpoint", () -> "http://" + minio.getHost() + ":" + minio.getMappedPort(9000));
        registry.add("workflow.s3.access-key", () -> "minioadmin");
        registry.add("workflow.s3.secret-key", () -> "minioadmin");
        registry.add("workflow.s3.bucket", () -> "workflow-files-w3");
        registry.add("workflow.workflow3.remote.host", sftp::getHost);
        registry.add("workflow.workflow3.remote.port", () -> sftp.getMappedPort(22));
        registry.add("workflow.workflow3.remote.user", () -> "fide");
        registry.add("workflow.workflow3.remote.password", () -> "fide");
        registry.add("workflow.workflow3.remote.path", () -> "/upload");
        registry.add("workflow.workflow3.inbound-path", () -> INBOUND_DIR.toString());
        registry.add("workflow.workflow3.ack-timeout-seconds", () -> 0);
        registry.add("workflow.workflow3.fide-api.base-url", () -> "noop://fide");
        registry.add("sdw.base-url", () -> "noop://sdw");
    }

    @Autowired
    private WorkflowIngestionService ingestionService;
    @Autowired
    private SftpService sftpService;
    @Autowired
    private WorkflowProperties workflowProperties;
    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;
    @Autowired
    private KafkaTopicsProperties topicsProperties;
    @Autowired
    private FileReceiptRepository fileReceiptRepository;
    @Autowired
    private TradeRecordRepository tradeRecordRepository;
    @Autowired
    private com.modulith.workflow.trade.service.TradeService tradeService;

    @Test
    void workflow3SendsTradesAndProcessesAcks() throws Exception {
        Files.createDirectories(INBOUND_DIR);
        String content = "T100,EQ,{\"notional\":100}\nT200,FUT,{\"notional\":200}";
        Path tmp = Files.createTempFile("workflow3-upload", ".csv");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        sftpService.pushFile(tmp, workflowProperties.getWorkflow3().getRemote(), "trades.csv");
        Path local = sftpService.pullFile(workflowProperties.getWorkflow3().getRemote(), "trades.csv", INBOUND_DIR.toString());

        var executor = Executors.newSingleThreadExecutor();
        Future<FileReceipt> future = executor.submit(() -> ingestionService.ingestWorkflow3(local));

        waitForTrades("T100", "T200");
        kafkaTemplate.send(topicsProperties.getAcks(), "{\"correlationId\":\"T100\",\"status\":\"ACK\",\"message\":\"ok\",\"version\":1}").get(5, TimeUnit.SECONDS);
        kafkaTemplate.send(topicsProperties.getAcks(), "{\"correlationId\":\"T200\",\"status\":\"ACK\",\"message\":\"ok\",\"version\":1}").get(5, TimeUnit.SECONDS);
        tradeService.handleAck("T100", "ACK", "ok");
        tradeService.handleAck("T200", "ACK", "ok");

        FileReceipt receipt = future.get(40, TimeUnit.SECONDS);
        executor.shutdownNow();
        waitForFileStatus(receipt.getId(), FileStatus.ACKED);

        assertThat(fileReceiptRepository.findById(receipt.getId())).isPresent();
        assertThat(tradeRecordRepository.findByTradeId("T100")).isPresent();
        assertThat(tradeRecordRepository.findByTradeId("T100").orElseThrow().getStatus()).isEqualTo(TradeStatus.ACKED);
        assertThat(tradeRecordRepository.findByTradeId("T200").orElseThrow().getStatus()).isEqualTo(TradeStatus.ACKED);
    }

    private void waitForFileStatus(Long fileId, FileStatus expected) throws InterruptedException {
        int attempts = 0;
        while (attempts < 80) {
            FileReceipt receipt = fileReceiptRepository.findById(fileId).orElseThrow();
            if (expected.equals(receipt.getStatus())) {
                return;
            }
            Thread.sleep(500);
            attempts++;
        }
        throw new IllegalStateException("File did not reach status " + expected);
    }

    private void waitForTrades(String... tradeIds) throws InterruptedException {
        int attempts = 0;
        while (attempts < 80) {
            boolean allPresent = java.util.Arrays.stream(tradeIds)
                    .allMatch(id -> tradeRecordRepository.findByTradeId(id).isPresent());
            if (allPresent) {
                return;
            }
            Thread.sleep(250);
            attempts++;
        }
        throw new IllegalStateException("Trades not created in time");
    }
}
