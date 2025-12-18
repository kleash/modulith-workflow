package com.modulith.workflow.integration;

import com.modulith.workflow.kafka.KafkaAdapter;
import com.modulith.workflow.kafka.SdwResponseListener;
import com.modulith.workflow.platform.audit.ManualActionAuditRepository;
import com.modulith.workflow.sftp.SftpService;
import com.modulith.workflow.trade.domain.TradeType;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.repository.AckOverrideRepository;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.trade.repository.TradeTypeRepository;
import com.modulith.workflow.workflows.repository.RepairPatchRepository;
import com.modulith.workflow.workflows.service.Workflow3Service;
import com.modulith.workflow.workflows.service.WorkflowIngestionService;
import com.modulith.workflow.workflows.orchestration.Workflow3AckCoordinator;
import com.modulith.workflow.workflows.orchestration.Workflow3SendStage;
import com.modulith.workflow.workflows.service.Workflow3ExportStage;
import com.modulith.workflow.workflows.service.Workflow3TypeRequestService;
import com.modulith.workflow.alerts.repository.AlertRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.util.concurrent.SettableListenableFuture;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = "spring.kafka.listener.auto-startup=false")
@ActiveProfiles("test")
@AutoConfigureMockMvc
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
    @MockBean
    private KafkaTemplate<String, String> kafkaTemplate;
    @Autowired
    private SdwResponseListener sdwResponseListener;
    @Autowired
    private KafkaAdapter kafkaAdapter;
    @Autowired
    private FileReceiptRepository fileReceiptRepository;
    @Autowired
    private TradeRecordRepository tradeRecordRepository;
    @Autowired
    private TradeTypeRepository tradeTypeRepository;
    @Autowired
    private Workflow3Service workflow3Service;
    @Autowired
    private Workflow3SendStage workflow3SendStage;
    @Autowired
    private Workflow3ExportStage exportStage;
    @Autowired
    private Workflow3AckCoordinator ackCoordinator;
    @Autowired
    private Workflow3TypeRequestService typeRequestService;
    @Autowired
    private AlertRepository alertRepository;
    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ManualActionAuditRepository manualActionAuditRepository;
    @Autowired
    private AckOverrideRepository ackOverrideRepository;
    @Autowired
    private RepairPatchRepository repairPatchRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void stubKafkaTemplate() {
        when(kafkaTemplate.send(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            SettableListenableFuture<SendResult<String, String>> future = new SettableListenableFuture<>();
            future.set(null);
            return future;
        });
    }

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
        sdwResponseListener.onResponse("{\"responses\":[{\"typeCode\":\"EQ\",\"status\":\"OK\"},{\"typeCode\":\"FUT\",\"status\":\"OK\"}],\"version\":1}");

        waitForTradeStatus("T100", TradeStatus.SENT_MUREX);

        kafkaAdapter.onAck("{\"correlationId\":\"T100\",\"status\":\"ACK\",\"message\":\"ok\",\"version\":1}");
        kafkaAdapter.onAck("{\"correlationId\":\"T200\",\"status\":\"ACK\",\"message\":\"ok\",\"version\":1}");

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
        sdwResponseListener.onResponse("{\"responses\":[{\"typeCode\":\"EQ\",\"status\":\"OK\"},{\"typeCode\":\"FUT\",\"status\":\"OK\"}],\"version\":1}");
        waitForTradeStatus("T300", TradeStatus.SENT_MUREX);

        kafkaAdapter.onAck("{\"correlationId\":\"T300\",\"status\":\"ACK\",\"message\":\"ok\",\"version\":1}");
        jdbcTemplate.update("update trade_record set acked_at = ? where trade_id = ?",
                Timestamp.from(Instant.now().minusSeconds(120)), "T300");
        exportStage.tryExport(receipt.getId());
        waitForTradeStatus("T300", TradeStatus.EXPORTED);
        FileReceipt partial = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(partial.getRecordsExported()).isEqualTo(1);

        kafkaAdapter.onAck("{\"correlationId\":\"T400\",\"status\":\"ACK\",\"message\":\"ok\",\"version\":1}");
        waitForTradeStatus("T400", TradeStatus.EXPORTED);
        FileReceipt exported = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(exported.getRecordsExported()).isEqualTo(2);

        // duplicate ack should not change exported counts
        kafkaAdapter.onAck("{\"correlationId\":\"T400\",\"status\":\"ACK\",\"message\":\"duplicate\",\"version\":1}");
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
        sdwResponseListener.onResponse(sdwPayload);
        sdwResponseListener.onResponse(sdwPayload);
        waitForTradeStatus("TD1", TradeStatus.SENT_MUREX);
        kafkaAdapter.onAck("{\"acks\":[{\"correlationId\":\"TD1\",\"status\":\"ACK\"},{\"correlationId\":\"TD2\",\"status\":\"ACK\"}],\"version\":1}");
        kafkaAdapter.onAck("{\"correlationId\":\"TD1\",\"status\":\"ACK\",\"message\":\"dup\"}");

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
        sdwResponseListener.onResponse("{\"responses\":[{\"typeCode\":\"EQ\",\"status\":\"OK\"},{\"typeCode\":\"FUT\",\"status\":\"OK\"}],\"version\":1}");
        waitForTradeStatus("A1", TradeStatus.SENT_MUREX);
        kafkaAdapter.onAck("{\"acks\":[{\"correlationId\":\"A1\",\"status\":\"ACK\"},{\"correlationId\":\"A2\",\"status\":\"ACK\"}],\"version\":1}");
        waitForFileStatus(r1.getId(), FileStatus.EXPORTED);

        // now respond for IRS/EQ used by file2
        sdwResponseListener.onResponse("{\"responses\":[{\"typeCode\":\"IRS\",\"status\":\"OK\"}],\"version\":1}");
        kafkaAdapter.onAck("{\"acks\":[{\"correlationId\":\"B1\",\"status\":\"ACK\"},{\"correlationId\":\"B2\",\"status\":\"ACK\"}],\"version\":1}");
        waitForFileStatus(r2.getId(), FileStatus.EXPORTED);
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void manualAckInjectionExportsAndAudits() throws Exception {
        Files.createDirectories(INBOUND_DIR);
        Files.createDirectories(OUTBOUND_DIR);
        Path local = writeInbound("workflow3-manual-ack.csv", "MA1,EQ,{}\nMA2,EQ,{}");

        FileReceipt receipt = ingestionService.ingestWorkflow3(local);
        workflow3Service.parseAndPrepare(receipt.getId(), local.toString());
        waitForTrades("MA1", "MA2");
        sdwResponseListener.onResponse("{\"responses\":[{\"typeCode\":\"EQ\",\"status\":\"OK\"}],\"version\":1}");
        workflow3SendStage.sendTrades(receipt.getId());
        waitForTradeStatus("MA1", TradeStatus.SENT_MUREX);

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/ops/workflow3/acks/manual")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"correlationId\":\"MA1\",\"target\":\"MUREX\",\"status\":\"ACK\",\"dryRun\":false,\"force\":false,\"reason\":\"test\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/ops/workflow3/acks/manual")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"correlationId\":\"MA2\",\"target\":\"MUREX\",\"status\":\"ACK\",\"dryRun\":false,\"force\":false,\"reason\":\"test\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

        waitForFileStatus(receipt.getId(), FileStatus.EXPORTED);
        assertThat(ackOverrideRepository.findByCorrelationIdAndTarget("MA1", "MUREX")).isPresent();
        assertThat(manualActionAuditRepository.search(receipt.getId(), "W3_ACK_INJECTED", receipt.getCorrelationId()))
                .isNotEmpty();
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
        sdwResponseListener.onResponse("{\"responses\":[{\"typeCode\":\"EQ\",\"status\":\"OK\"}],\"version\":1}");
        waitForTradeStatus("R1", TradeStatus.SENT_MUREX);

        // only ack first trade
        kafkaAdapter.onAck("{\"correlationId\":\"R1\",\"status\":\"ACK\"}");
        waitForTradeStatus("R1", TradeStatus.MUREX_ACKED);

        // simulate restart by re-invoking send + export stages from persisted state
        workflow3SendStage.sendTrades(receipt.getId());
        exportStage.tryExport(receipt.getId());
        // now ack second trade; export should complete
        kafkaAdapter.onAck("{\"correlationId\":\"R2\",\"status\":\"ACK\"}");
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

        jdbcTemplate.update("update trade_type_request set created_at = ? where type_code = ?",
                Timestamp.from(Instant.now().minusSeconds(120)), "NEW");
        typeRequestService.timeoutPendingRequests();
        assertThat(alertRepository.findAll()).anyMatch(a -> a.getType().equals("WORKFLOW3_SDW_TIMEOUT"));

        // late success response flips trade ready and exported after ack
        sdwResponseListener.onResponse("{\"responses\":[{\"typeCode\":\"NEW\",\"status\":\"OK\"}],\"version\":1}");
        waitForTradeStatus("TO1", TradeStatus.SENT_MUREX);
        kafkaAdapter.onAck("{\"correlationId\":\"TO1\",\"status\":\"ACK\"}");
        waitForFileStatus(receipt.getId(), FileStatus.EXPORTED);
        workflowProperties.getWorkflow3().setTypeRequestTimeoutSeconds(originalTimeout);
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void repairTradeAndResumeSend() throws Exception {
        Files.createDirectories(INBOUND_DIR);
        Files.createDirectories(OUTBOUND_DIR);
        Path local = writeInbound("workflow3-repair.csv", "RP1,MISS,{\"n\":1}");

        if (tradeTypeRepository.findByCode("EQ").isEmpty()) {
            tradeTypeRepository.save(TradeType.builder()
                    .code("EQ")
                    .description("Equity")
                    .source("OPS")
                    .receivedAt(Instant.now())
                    .build());
        }

        FileReceipt receipt = ingestionService.ingestWorkflow3(local);
        workflow3Service.parseAndPrepare(receipt.getId(), local.toString());
        waitForTrades("RP1");

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/ops/workflow3/trades/repair")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tradeIds\":[\"RP1\"],\"patchType\":\"REPLACE\",\"patch\":{\"typeCode\":\"EQ\",\"status\":\"TYPE_READY\",\"payload\":{\"fixed\":true}},\"dryRun\":false,\"reason\":\"repair\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

        assertThat(repairPatchRepository.findByScopeAndTargetIdOrderByAppliedAtDesc("TRADE", "RP1")).isNotEmpty();
        assertThat(manualActionAuditRepository.search(receipt.getId(), "W3_REPAIR_TRADE", receipt.getCorrelationId()))
                .isNotEmpty();

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/ops/workflow3/files/" + receipt.getId() + "/retry/send-trades")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tradeIds\":[\"RP1\"],\"force\":false,\"dryRun\":false,\"reason\":\"retry\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

        waitForTradeStatus("RP1", TradeStatus.SENT_MUREX);
        kafkaAdapter.onAck("{\"correlationId\":\"RP1\",\"status\":\"ACK\",\"message\":\"ok\",\"version\":1}")
                ;
        waitForFileStatus(receipt.getId(), FileStatus.EXPORTED);
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void pauseStopsAutoExportUntilResume() throws Exception {
        Files.createDirectories(INBOUND_DIR);
        Files.createDirectories(OUTBOUND_DIR);
        Path local = writeInbound("workflow3-paused.csv", "P1,EQ,{}\nP2,EQ,{}");

        FileReceipt receipt = ingestionService.ingestWorkflow3(local);
        workflow3Service.parseAndPrepare(receipt.getId(), local.toString());
        waitForTrades("P1", "P2");
        sdwResponseListener.onResponse("{\"responses\":[{\"typeCode\":\"EQ\",\"status\":\"OK\"}],\"version\":1}");
        workflow3SendStage.sendTrades(receipt.getId());
        waitForTradeStatus("P1", TradeStatus.SENT_MUREX);
        waitForTradeStatus("P2", TradeStatus.SENT_MUREX);

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/ops/workflow3/files/" + receipt.getId() + "/state/pause")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dryRun\":false,\"reason\":\"pause\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

        kafkaAdapter.onAck("{\"correlationId\":\"P1\",\"status\":\"ACK\",\"message\":\"ok\",\"version\":1}");
        kafkaAdapter.onAck("{\"correlationId\":\"P2\",\"status\":\"ACK\",\"message\":\"ok\",\"version\":1}");
        waitForTradeStatus("P2", TradeStatus.MUREX_ACKED);

        FileReceipt paused = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(paused.getStatus()).isNotEqualTo(FileStatus.EXPORTED);

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/ops/workflow3/files/" + receipt.getId() + "/state/resume")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dryRun\":false,\"reason\":\"resume\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

        ackCoordinator.scanPendingAcks();
        waitForFileStatus(receipt.getId(), FileStatus.EXPORTED);
    }

    @Test
    @WithMockUser(roles = "OPS_WRITE")
    void backfillWaitingAcksIsIdempotent() throws Exception {
        Files.createDirectories(INBOUND_DIR);
        Path local = writeInbound("workflow3-backfill.csv", "BF1,EQ,{}");

        FileReceipt receipt = ingestionService.ingestWorkflow3(local);
        workflow3Service.parseAndPrepare(receipt.getId(), local.toString());
        waitForTrades("BF1");
        sdwResponseListener.onResponse("{\"responses\":[{\"typeCode\":\"EQ\",\"status\":\"OK\"}],\"version\":1}");
        workflow3SendStage.sendTrades(receipt.getId());
        waitForTradeStatus("BF1", TradeStatus.SENT_MUREX);

        FileReceipt initial = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        int sentBefore = initial.getRecordsSent();

        jdbcTemplate.update("update file_receipt set updated_at = ? where id = ?",
                Timestamp.from(Instant.now().minusSeconds(3600)), receipt.getId());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/ops/workflow3/backfill/waiting-acks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"olderThanMinutes\":1,\"limit\":10,\"dryRun\":false,\"reason\":\"backfill\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

        FileReceipt afterFirst = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        int sentAfterFirst = afterFirst.getRecordsSent();
        assertThat(sentAfterFirst).isGreaterThan(sentBefore);

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/ops/workflow3/backfill/waiting-acks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"olderThanMinutes\":1,\"limit\":10,\"dryRun\":false,\"reason\":\"backfill\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());

        FileReceipt afterSecond = fileReceiptRepository.findById(receipt.getId()).orElseThrow();
        assertThat(afterSecond.getRecordsSent()).isEqualTo(sentAfterFirst);
    }

    private Path writeInbound(String fileName, String content) throws Exception {
        Path tmp = Files.createTempFile("workflow3-upload", ".csv");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        sftpService.pushFile(tmp, workflowProperties.getWorkflow3().getRemote(), fileName);
        return sftpService.pullFile(workflowProperties.getWorkflow3().getRemote(), fileName, INBOUND_DIR.toString());
    }

    private void waitForFileStatus(Long fileId, FileStatus expected) throws InterruptedException {
        int attempts = 0;
        FileStatus last = null;
        while (attempts < 80) {
            FileReceipt receipt = fileReceiptRepository.findById(fileId).orElseThrow();
            last = receipt.getStatus();
            if (expected.equals(receipt.getStatus())) {
                return;
            }
            if (attempts % 10 == 0) {
                System.out.println("Waiting for file " + fileId + " status=" + receipt.getStatus() +
                        " acked=" + receipt.getRecordsAcked() + " exported=" + receipt.getRecordsExported());
            }
            Thread.sleep(500);
            attempts++;
        }
        throw new IllegalStateException("File did not reach status " + expected + " last=" + last);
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
