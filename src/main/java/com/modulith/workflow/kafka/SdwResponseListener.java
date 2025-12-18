package com.modulith.workflow.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.modulith.workflow.workflows.orchestration.Workflow3SendStage;
import com.modulith.workflow.workflows.service.Workflow3TypeRequestService;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class SdwResponseListener {

    private static final Logger log = LoggerFactory.getLogger(SdwResponseListener.class);
    private final Workflow3TypeRequestService typeRequestService;
    private final KafkaTopicsProperties topicsProperties;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final Workflow3SendStage workflow3SendStage;
    private final FileReceiptRepository fileReceiptRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @KafkaListener(topics = "#{@kafkaTopicsProperties.sdwResponses}", groupId = "modulith-workflow-sdw")
    public void onResponse(String message) {
        try {
            JsonNode json = objectMapper.readTree(message);
            List<Workflow3TypeRequestService.TypeResponse> responses = new ArrayList<>();
            if (json.has("responses") && json.get("responses").isArray()) {
                for (JsonNode node : json.get("responses")) {
                    responses.add(toResponse(node));
                }
            } else if (json.isArray()) {
                for (JsonNode node : json) {
                    responses.add(toResponse(node));
                }
            } else {
                responses.add(toResponse(json));
            }
            var fileIds = typeRequestService.handleResponses(responses);
            for (Long fileId : fileIds) {
                Optional<FileReceipt> receipt = fileReceiptRepository.findById(fileId);
                if (receipt.isEmpty()) {
                    continue;
                }
                if (receipt.get().isPaused() || receipt.get().isIgnored() || receipt.get().isForceComplete()) {
                    log.info("Skipping send for workflow3 file {} due to state flags", fileId);
                    continue;
                }
                workflow3SendStage.sendTrades(fileId);
            }
            log.info("Processed {} SDW responses impacting files {}", responses.size(), fileIds);
        } catch (Exception e) {
            log.error("Failed to process SDW response {}", message, e);
            sendToDlq("sdw-response", message, e.getMessage());
        }
    }

    private Workflow3TypeRequestService.TypeResponse toResponse(JsonNode node) {
        String requestId = node.has("requestId") ? node.get("requestId").asText() : null;
        String typeCode = node.has("typeCode") ? node.get("typeCode").asText() : null;
        String status = node.has("status") ? node.get("status").asText() : null;
        String description = node.has("description") ? node.get("description").asText() : null;
        String message = node.has("message") ? node.get("message").asText() : null;
        return new Workflow3TypeRequestService.TypeResponse(requestId, typeCode, status, message, description);
    }

    private void sendToDlq(String key, Object payload, String error) {
        try {
            var dlqBody = new java.util.HashMap<String, Object>();
            dlqBody.put("origin", "sdw-response");
            dlqBody.put("payload", payload);
            dlqBody.put("error", error);
            String body = objectMapper.writeValueAsString(dlqBody);
            kafkaTemplate.send(topicsProperties.getDlq(), key, body);
        } catch (Exception ex) {
            log.error("Failed to send SDW response to DLQ", ex);
        }
    }
}
