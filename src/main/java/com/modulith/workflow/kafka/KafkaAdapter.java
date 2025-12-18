package com.modulith.workflow.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.workflows.orchestration.Workflow3AckCoordinator;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Recover;
import org.springframework.retry.annotation.Retryable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class KafkaAdapter {

    private static final Logger log = LoggerFactory.getLogger(KafkaAdapter.class);
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final KafkaTopicsProperties topicsProperties;
    private final TradeService tradeService;
    private final Workflow3AckCoordinator workflow3AckCoordinator;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Retryable(maxAttempts = 3, backoff = @Backoff(delay = 500, multiplier = 2))
    public void sendTrade(TradeRecord record, Long fileId) {
        try {
            Map<String, Object> message = buildMessage(record, fileId);
            String body = objectMapper.writeValueAsString(message);
            kafkaTemplate.send(topicsProperties.getTrades(), record.getTradeId(), body).get();
            tradeService.markSentToMurex(record.getTradeId(), record.getMxCorrelationId());
            log.info("Sent trade {} to topic {}", record.getTradeId(), topicsProperties.getTrades());
        } catch (Exception e) {
            sendToDlq(record.getTradeId(), buildMessage(record, fileId), e.getMessage());
            throw new IllegalStateException("Unable to send trade", e);
        }
    }

    @Recover
    public void recoverSend(Exception e, TradeRecord record, Long fileId) {
        sendToDlq(record.getTradeId(), buildMessage(record, fileId), e.getMessage());
    }

    @KafkaListener(topics = "#{@kafkaTopicsProperties.acks}", groupId = "modulith-workflow")
    public void onAck(String message) {
        try {
            JsonNode json = objectMapper.readTree(message);
            if (json.has("acks") && json.get("acks").isArray()) {
                for (JsonNode node : json.get("acks")) {
                    dispatchAck(node);
                }
            } else if (json.isArray()) {
                for (JsonNode node : json) {
                    dispatchAck(node);
                }
            } else {
                dispatchAck(json);
            }
        } catch (Exception e) {
            log.error("Failed to process ack message {}", message, e);
            sendToDlq("ack-processing", message, e.getMessage());
        }
    }

    private void dispatchAck(JsonNode json) {
        if (json == null || !json.has("correlationId") || !json.has("status")) {
            log.warn("Ignoring malformed ack payload {}", json);
            return;
        }
        String correlationId = json.get("correlationId").asText();
        String status = json.get("status").asText();
        String detail = json.has("message") ? json.get("message").asText() : null;
        workflow3AckCoordinator.handleAck(correlationId, status, detail);
        log.info("Received ack for correlation {} status {}", correlationId, status);
    }

    private void sendToDlq(String key, Object payload, String error) {
        try {
            Map<String, Object> dlqMessage = new HashMap<>();
            dlqMessage.put("origin", "murex");
            dlqMessage.put("payload", payload);
            dlqMessage.put("error", error);
            String body = objectMapper.writeValueAsString(dlqMessage);
            kafkaTemplate.send(topicsProperties.getDlq(), key, body);
        } catch (Exception ex) {
            log.error("Failed to send to DLQ", ex);
        }
    }

    private Map<String, Object> buildMessage(TradeRecord record, Long fileId) {
        Map<String, Object> message = new HashMap<>();
        message.put("tradeId", record.getTradeId());
        message.put("typeCode", record.getTypeCode());
        message.put("payload", record.getPayload());
        message.put("fileId", fileId);
        message.put("correlationId", record.getMxCorrelationId());
        message.put("version", 1);
        return message;
    }
}
