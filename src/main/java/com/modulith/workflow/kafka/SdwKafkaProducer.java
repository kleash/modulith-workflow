package com.modulith.workflow.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.modulith.workflow.workflows.domain.FileReceipt;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Recover;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class SdwKafkaProducer {

    private static final Logger log = LoggerFactory.getLogger(SdwKafkaProducer.class);
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final KafkaTopicsProperties topicsProperties;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Retryable(maxAttempts = 3, backoff = @Backoff(delay = 500, multiplier = 2))
    public void sendTypeRequest(String typeCode, String requestId, FileReceipt receipt) {
        try {
            Map<String, Object> payload = buildPayload(typeCode, requestId, receipt);
            String body = objectMapper.writeValueAsString(payload);
            kafkaTemplate.send(topicsProperties.getSdwRequests(), typeCode, body).get();
            log.info("Sent SDW type request {} for code {} on topic {}", requestId, typeCode, topicsProperties.getSdwRequests());
        } catch (Exception e) {
            sendToDlq("sdw-type-request-" + typeCode, buildPayload(typeCode, requestId, receipt), e.getMessage());
            throw new IllegalStateException("Failed to send SDW type request", e);
        }
    }

    @Recover
    public void recoverSend(Exception e, String typeCode, String requestId, FileReceipt receipt) {
        sendToDlq("sdw-type-request-" + typeCode, buildPayload(typeCode, requestId, receipt), e.getMessage());
    }

    private void sendToDlq(String key, Object payload, String error) {
        try {
            Map<String, Object> dlqMessage = new HashMap<>();
            dlqMessage.put("origin", "sdw-type-request");
            dlqMessage.put("payload", payload);
            dlqMessage.put("error", error);
            String body = objectMapper.writeValueAsString(dlqMessage);
            kafkaTemplate.send(topicsProperties.getDlq(), key, body);
        } catch (Exception ex) {
            log.error("Failed to send SDW request to DLQ", ex);
        }
    }

    private Map<String, Object> buildPayload(String typeCode, String requestId, FileReceipt receipt) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("requestId", requestId);
        payload.put("typeCode", typeCode);
        payload.put("fileId", receipt.getId());
        payload.put("correlationId", receipt.getCorrelationId());
        payload.put("version", 1);
        return payload;
    }
}
