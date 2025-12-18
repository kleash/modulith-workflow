package com.modulith.workflow.integration;

import com.modulith.workflow.kafka.KafkaTopicsProperties;
import com.modulith.workflow.ops.DlqRedriveRequest;
import com.modulith.workflow.ops.DlqRedriveResponse;
import com.modulith.workflow.ops.DlqService;
import com.modulith.workflow.platform.error.OpsException;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.repository.RetryJobRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class DlqRedriveIntegrationTest {

    @Container
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.5.0"));

    @DynamicPropertySource
    static void overrideProps(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("kafka.topics.dlq", () -> "mx.trades.dlq.test");
        registry.add("kafka.topics.acks", () -> "mx.trades.ack.test");
        registry.add("kafka.topics.trades", () -> "mx.trades.test");
        registry.add("kafka.topics.sdw-requests", () -> "sdw.trade-types.request.test");
        registry.add("kafka.topics.sdw-responses", () -> "sdw.trade-types.response.test");
        registry.add("workflow.workflow3.ack-timeout-seconds", () -> 0);
        registry.add("workflow.workflow3.export-cutoff-seconds", () -> 9999);
    }

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;
    @Autowired
    private KafkaTopicsProperties topicsProperties;
    @Autowired
    private DlqService dlqService;
    @Autowired
    private FileReceiptRepository fileReceiptRepository;
    @Autowired
    private TradeRecordRepository tradeRecordRepository;
    @Autowired
    private RetryJobRepository retryJobRepository;

    @Test
    void redriveAckMessageIsIdempotent() throws Exception {
        FileReceipt receipt = fileReceiptRepository.save(FileReceipt.builder()
                .workflow("workflow3")
                .fileName("dlq-ack.csv")
                .status(FileStatus.AWAITING_ACKS)
                .recordsProcessed(2)
                .correlationId("corr-dlq")
                .build());
        tradeRecordRepository.save(TradeRecord.builder()
                .tradeId("DLQ1")
                .mxCorrelationId("DLQ1")
                .status(TradeStatus.SENT_MUREX)
                .fileReceipt(receipt)
                .build());

        String dlqPayload = "{\"origin\":\"ack-processing\",\"payload\":{\"correlationId\":\"DLQ1\",\"status\":\"ACK\"},\"error\":\"test\"}";
        SendResult<String, String> result = kafkaTemplate.send(topicsProperties.getDlq(), "DLQ1", dlqPayload)
                .get(5, TimeUnit.SECONDS);
        DlqRedriveRequest request = new DlqRedriveRequest(
                result.getRecordMetadata().partition(),
                result.getRecordMetadata().offset(),
                null,
                false,
                "test");

        DlqRedriveResponse response = dlqService.redrive("dlq", request);
        TradeRecord updated = tradeRecordRepository.findByTradeId("DLQ1").orElseThrow();
        String expectedKey = topicsProperties.getDlq() + ":" + request.partition() + ":" + request.offset();

        assertThat(response.dryRun()).isFalse();
        assertThat(updated.getStatus()).isEqualTo(TradeStatus.MUREX_ACKED);
        assertThat(retryJobRepository.findAll())
                .anyMatch(job -> expectedKey.equals(job.getIdempotencyKey()));

        assertThatThrownBy(() -> dlqService.redrive("dlq", request))
                .isInstanceOf(OpsException.class);
    }
}
