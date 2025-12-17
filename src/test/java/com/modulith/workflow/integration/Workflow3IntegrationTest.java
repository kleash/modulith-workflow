package com.modulith.workflow.integration;

import com.modulith.workflow.kafka.KafkaTopicsProperties;
import com.modulith.workflow.sftp.SftpService;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.workflows.service.Workflow3Service;
import com.modulith.workflow.workflows.service.WorkflowIngestionService;
import com.modulith.workflow.workflows.orchestration.Workflow3SendStage;
import com.modulith.workflow.workflows.service.Workflow3ExportStage;
import com.modulith.workflow.workflows.service.Workflow3TypeRequestService;
import com.modulith.workflow.alerts.repository.AlertRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class Workflow3IntegrationTest {

    private static final Path INBOUND_DIR = Path.of("target/it/workflow3/inbound");
    private static final Path OUTBOUND_DIR = Path.of("target/it/workflow3/outbound");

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
        registry.add("workflow.workflow3.outbound-path", () -> OUTBOUND_DIR.toString());
        registry.add("workflow.workflow3.ack-timeout-seconds", () -> 0);
        registry.add("workflow.workflow3.export-cutoff-seconds", () -> 1);
        registry.add("workflow.workflow3.type-request-timeout-seconds", () -> 30);
        registry.add("workflow.workflow3.export-remote.host", sftp::getHost);
        registry.add("workflow.workflow3.export-remote.port", () -> sftp.getMappedPort(22));
        registry.add("workflow.workflow3.export-remote.user", () -> "fide");
        registry.add("workflow.workflow3.export-remote.password", () -> "fide");
        registry.add("workflow.workflow3.export-remote.path", () -> "/upload");
        registry.add("kafka.topics.sdw-requests", () -> "sdw.trade-types.request.v1");
        registry.add("kafka.topics.sdw-responses", () -> "sdw.trade-types.response.v1");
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
    private Workflow3Service workflow3Service;
    @Autowired
    private Workflow3SendStage workflow3SendStage;
    @Autowired
    private Workflow3ExportStage exportStage;
    @Autowired
    private Workflow3TypeRequestService typeRequestService;
    @Autowired
    private AlertRepository alertRepository;

    @Test
    void workflow3SendsTradesProcessesTypeResponsesAndExports() throws Exception {
        Files.createDirectories(INBOUND_DIR);
        Files.createDirectories(OUTBOUND_DIR);
        String content = "T100,EQ,{\"notional\":100}\nT200,FUT,{\"notional\":200}";
        Path tmp = Files.createTempFile("workflow3-upload", ".csv");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        sftpService.pushFile(tmp, workflowProperties.getWorkflow3().getRemote(), "trades.csv");
        Path local = sftpService.pullFile(workflowProperties.getWorkflow3().getRemote(), "trades.csv", INBOUND_DIR.toString());

        FileReceipt receipt = ingestionService.ingestWorkflow3(local);
        workflow3Service.parseAndPrepare(receipt.getId(), local.toString());
        workflow3SendStage.sendTrades(receipt.getId());

        waitForTrades("T100", "T200");
        kafkaTemplate.send(topicsProperties.getSdwResponses(), "{\"responses\":[{\"typeCode\":\"EQ\",\"status\":\"OK\"},{\"typeCode\":\"FUT\",\"status\":\"OK\"}],\"version\":1}").get(5, TimeUnit.SECONDS);

        waitForTradeStatus("T100", TradeStatus.SENT_MUREX);

        kafkaTemplate.send(topicsProperties.getAcks(), "{\"correlationId\":\"T100\",\"status\":\"ACK\",\"message\":\"ok\",\"version\":1}").get(5, TimeUnit.SECONDS);
        kafkaTemplate.send(topicsProperties.getAcks(), "{\"correlationId\":\"T200\",\"status\":\"ACK\",\"message\":\"ok\",\"version\":1}").get(5, TimeUnit.SECONDS);

        waitForFileStatus(receipt.getId(), FileStatus.EXPORTED);

        assertThat(fileReceiptRepository.findById(receipt.getId())).isPresent();
        assertThat(tradeRecordRepository.findByTradeId("T100")).isPresent();
        assertThat(tradeRecordRepository.findByTradeId("T100").orElseThrow().getStatus()).isEqualTo(TradeStatus.EXPORTED);
        assertThat(tradeRecordRepository.findByTradeId("T200").orElseThrow().getStatus()).isEqualTo(TradeStatus.EXPORTED);
        assertThat(sftpService.listRemoteFiles(workflowProperties.getWorkflow3().getExportRemote()))
                .anyMatch(name -> name.contains("workflow3-file"));
    }

    @Test
    void tradesExportIndependentlyAfterCutoff() throws Exception {
        Files.createDirectories(INBOUND_DIR);
        Files.createDirectories(OUTBOUND_DIR);
        String content = "T300,EQ,{\"n\":1}\nT400,FUT,{\"n\":2}";
        Path tmp = Files.createTempFile("workflow3-upload", ".csv");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        sftpService.pushFile(tmp, workflowProperties.getWorkflow3().getRemote(), "trades-cutoff.csv");
        Path local = sftpService.pullFile(workflowProperties.getWorkflow3().getRemote(), "trades-cutoff.csv", INBOUND_DIR.toString());

        FileReceipt receipt = ingestionService.ingestWorkflow3(local);
        workflow3Service.parseAndPrepare(receipt.getId(), local.toString());
        workflow3SendStage.sendTrades(receipt.getId());
        waitForTrades("T300", "T400");
        kafkaTemplate.send(topicsProperties.getSdwResponses(), "{\"responses\":[{\"typeCode\":\"EQ\",\"status\":\"OK\"},{\"typeCode\":\"FUT\",\"status\":\"OK\"}],\"version\":1}").get(5, TimeUnit.SECONDS);
        waitForTradeStatus("T300", TradeStatus.SENT_MUREX);

        kafkaTemplate.send(topicsProperties.getAcks(), "{\"correlationId\":\"T300\",\"status\":\"ACK\",\"message\":\"ok\",\"version\":1}").get(5, TimeUnit.SECONDS);
        Thread.sleep(1500);
        exportStage.tryExport(receipt.getId());
        waitForTradeStatus("T300", TradeStatus.EXPORTED);
        FileReceipt partial = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(partial.getRecordsExported()).isEqualTo(1);

        kafkaTemplate.send(topicsProperties.getAcks(), "{\"correlationId\":\"T400\",\"status\":\"ACK\",\"message\":\"ok\",\"version\":1}").get(5, TimeUnit.SECONDS);
        waitForTradeStatus("T400", TradeStatus.EXPORTED);
        FileReceipt exported = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(exported.getRecordsExported()).isEqualTo(2);

        // duplicate ack should not change exported counts
        kafkaTemplate.send(topicsProperties.getAcks(), "{\"correlationId\":\"T400\",\"status\":\"ACK\",\"message\":\"duplicate\",\"version\":1}").get(5, TimeUnit.SECONDS);
        Thread.sleep(1000);
        FileReceipt afterDuplicate = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(afterDuplicate.getRecordsExported()).isEqualTo(2);
    }

    @Test
    void duplicateMessagesDoNotDoubleProcessOrExport() throws Exception {
        Files.createDirectories(INBOUND_DIR);
        Files.createDirectories(OUTBOUND_DIR);
        Path local = writeInbound("workflow3-dupes.csv", "TD1,EQ,{}\nTD2,EQ,{}");

        FileReceipt receipt = ingestionService.ingestWorkflow3(local);
        workflow3Service.parseAndPrepare(receipt.getId(), local.toString());
        workflow3SendStage.sendTrades(receipt.getId());
        waitForTrades("TD1", "TD2");

        // duplicate SDW response and ACKs
        String sdwPayload = "{\"responses\":[{\"typeCode\":\"EQ\",\"status\":\"OK\"}],\"version\":1}";
        kafkaTemplate.send(topicsProperties.getSdwResponses(), sdwPayload).get(5, TimeUnit.SECONDS);
        kafkaTemplate.send(topicsProperties.getSdwResponses(), sdwPayload).get(5, TimeUnit.SECONDS);
        waitForTradeStatus("TD1", TradeStatus.SENT_MUREX);
        kafkaTemplate.send(topicsProperties.getAcks(), "{\"acks\":[{\"correlationId\":\"TD1\",\"status\":\"ACK\"},{\"correlationId\":\"TD2\",\"status\":\"ACK\"}],\"version\":1}").get(5, TimeUnit.SECONDS);
        kafkaTemplate.send(topicsProperties.getAcks(), "{\"correlationId\":\"TD1\",\"status\":\"ACK\",\"message\":\"dup\"}").get(5, TimeUnit.SECONDS);

        waitForFileStatus(receipt.getId(), FileStatus.EXPORTED);
        FileReceipt exported = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(exported.getRecordsExported()).isEqualTo(2);
    }

    @Test
    void concurrentFilesProgressIndependently() throws Exception {
        Files.createDirectories(INBOUND_DIR);
        Files.createDirectories(OUTBOUND_DIR);
        Path local1 = writeInbound("workflow3-fileA.csv", "A1,EQ,{}\nA2,FUT,{}");
        Path local2 = writeInbound("workflow3-fileB.csv", "B1,IRS,{}\nB2,EQ,{}");

        FileReceipt r1 = ingestionService.ingestWorkflow3(local1);
        FileReceipt r2 = ingestionService.ingestWorkflow3(local2);
        workflow3Service.parseAndPrepare(r1.getId(), local1.toString());
        workflow3Service.parseAndPrepare(r2.getId(), local2.toString());
        workflow3SendStage.sendTrades(r1.getId());
        workflow3SendStage.sendTrades(r2.getId());

        waitForTrades("A1", "A2", "B1", "B2");
        // respond to EQ/FUT first to allow file1 to finish
        kafkaTemplate.send(topicsProperties.getSdwResponses(), "{\"responses\":[{\"typeCode\":\"EQ\",\"status\":\"OK\"},{\"typeCode\":\"FUT\",\"status\":\"OK\"}],\"version\":1}").get(5, TimeUnit.SECONDS);
        waitForTradeStatus("A1", TradeStatus.SENT_MUREX);
        kafkaTemplate.send(topicsProperties.getAcks(), "{\"acks\":[{\"correlationId\":\"A1\",\"status\":\"ACK\"},{\"correlationId\":\"A2\",\"status\":\"ACK\"}],\"version\":1}").get(5, TimeUnit.SECONDS);
        waitForFileStatus(r1.getId(), FileStatus.EXPORTED);

        // now respond for IRS/EQ used by file2
        kafkaTemplate.send(topicsProperties.getSdwResponses(), "{\"responses\":[{\"typeCode\":\"IRS\",\"status\":\"OK\"}],\"version\":1}").get(5, TimeUnit.SECONDS);
        kafkaTemplate.send(topicsProperties.getAcks(), "{\"acks\":[{\"correlationId\":\"B1\",\"status\":\"ACK\"},{\"correlationId\":\"B2\",\"status\":\"ACK\"}],\"version\":1}").get(5, TimeUnit.SECONDS);
        waitForFileStatus(r2.getId(), FileStatus.EXPORTED);
    }

    @Test
    void restartLikeResumeContinuesPendingTrades() throws Exception {
        Files.createDirectories(INBOUND_DIR);
        Files.createDirectories(OUTBOUND_DIR);
        Path local = writeInbound("workflow3-resume.csv", "R1,EQ,{}\nR2,EQ,{}");

        FileReceipt receipt = ingestionService.ingestWorkflow3(local);
        workflow3Service.parseAndPrepare(receipt.getId(), local.toString());
        workflow3SendStage.sendTrades(receipt.getId());
        waitForTrades("R1", "R2");
        kafkaTemplate.send(topicsProperties.getSdwResponses(), "{\"responses\":[{\"typeCode\":\"EQ\",\"status\":\"OK\"}],\"version\":1}").get(5, TimeUnit.SECONDS);
        waitForTradeStatus("R1", TradeStatus.SENT_MUREX);

        // only ack first trade
        kafkaTemplate.send(topicsProperties.getAcks(), "{\"correlationId\":\"R1\",\"status\":\"ACK\"}").get(5, TimeUnit.SECONDS);
        Thread.sleep(500);

        // simulate restart by re-invoking send + export stages from persisted state
        workflow3SendStage.sendTrades(receipt.getId());
        exportStage.tryExport(receipt.getId());
        // now ack second trade; export should complete
        kafkaTemplate.send(topicsProperties.getAcks(), "{\"correlationId\":\"R2\",\"status\":\"ACK\"}").get(5, TimeUnit.SECONDS);
        waitForFileStatus(receipt.getId(), FileStatus.EXPORTED);
    }

    @Test
    void sdwTimeoutRaisesAlertAndLateSuccessRecovers() throws Exception {
        Files.createDirectories(INBOUND_DIR);
        Path local = writeInbound("workflow3-timeout.csv", "TO1,NEW,{}");
        int originalTimeout = workflowProperties.getWorkflow3().getTypeRequestTimeoutSeconds();
        workflowProperties.getWorkflow3().setTypeRequestTimeoutSeconds(1);
        alertRepository.deleteAll();

        FileReceipt receipt = ingestionService.ingestWorkflow3(local);
        workflow3Service.parseAndPrepare(receipt.getId(), local.toString());
        workflow3SendStage.sendTrades(receipt.getId());

        // wait for timeout scanner
        Thread.sleep(1500);
        typeRequestService.timeoutPendingRequests();
        assertThat(alertRepository.findAll()).anyMatch(a -> a.getType().equals("WORKFLOW3_SDW_TIMEOUT"));

        // late success response flips trade ready and exported after ack
        kafkaTemplate.send(topicsProperties.getSdwResponses(), "{\"responses\":[{\"typeCode\":\"NEW\",\"status\":\"OK\"}],\"version\":1}").get(5, TimeUnit.SECONDS);
        waitForTradeStatus("TO1", TradeStatus.SENT_MUREX);
        kafkaTemplate.send(topicsProperties.getAcks(), "{\"correlationId\":\"TO1\",\"status\":\"ACK\"}").get(5, TimeUnit.SECONDS);
        waitForFileStatus(receipt.getId(), FileStatus.EXPORTED);
        workflowProperties.getWorkflow3().setTypeRequestTimeoutSeconds(originalTimeout);
    }

    private Path writeInbound(String fileName, String content) throws Exception {
        Path tmp = Files.createTempFile("workflow3-upload", ".csv");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        sftpService.pushFile(tmp, workflowProperties.getWorkflow3().getRemote(), fileName);
        return sftpService.pullFile(workflowProperties.getWorkflow3().getRemote(), fileName, INBOUND_DIR.toString());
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

    private void waitForTradeStatus(String tradeId, TradeStatus status) throws InterruptedException {
        int attempts = 0;
        while (attempts < 80) {
            var recordOpt = tradeRecordRepository.findByTradeId(tradeId);
            if (recordOpt.isPresent() && status.equals(recordOpt.get().getStatus())) {
                return;
            }
            Thread.sleep(250);
            attempts++;
        }
        throw new IllegalStateException("Trade " + tradeId + " did not reach status " + status);
    }
}
