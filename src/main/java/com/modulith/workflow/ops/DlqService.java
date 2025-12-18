package com.modulith.workflow.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.modulith.workflow.kafka.KafkaAdapter;
import com.modulith.workflow.kafka.KafkaTopicsProperties;
import com.modulith.workflow.kafka.SdwKafkaProducer;
import com.modulith.workflow.kafka.SdwResponseListener;
import com.modulith.workflow.platform.audit.ManualActionAuditService;
import com.modulith.workflow.platform.error.OpsException;
import com.modulith.workflow.platform.security.UserContext;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.RetryJob;
import com.modulith.workflow.workflows.domain.RetryJobStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.repository.RetryJobRepository;
import com.modulith.workflow.workflows.orchestration.Workflow3SendStage;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DlqService {

    private final KafkaProperties kafkaProperties;
    private final KafkaTopicsProperties topicsProperties;
    private final KafkaAdapter kafkaAdapter;
    private final SdwResponseListener sdwResponseListener;
    private final SdwKafkaProducer sdwKafkaProducer;
    private final TradeRecordRepository tradeRecordRepository;
    private final FileReceiptRepository fileReceiptRepository;
    private final Workflow3SendStage workflow3SendStage;
    private final ManualActionAuditService auditService;
    private final UserContext userContext;
    private final RetryJobRepository retryJobRepository;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final DlqMessageValidator validator = new DlqMessageValidator(objectMapper);

    public List<DlqMessageView> inspect(String topic, int limit) {
        String resolved = resolveTopic(topic);
        List<ConsumerRecord<String, String>> records = fetchTail(resolved, limit);
        return records.stream()
                .sorted((left, right) -> Long.compare(right.offset(), left.offset()))
                .limit(limit)
                .map(record -> toView(resolved, record))
                .toList();
    }

    public DlqRedriveResponse redrive(String topic, DlqRedriveRequest request) {
        String resolved = resolveTopic(topic);
        ConsumerRecord<String, String> record = fetchRecord(resolved, request.partition(), request.offset());
        DlqEnvelope envelope = parseEnvelope(record.value());
        DlqMessageValidator.ValidationResult result = validator.validate(envelope);
        if (!result.valid()) {
            throw new OpsException("DLQ_SCHEMA_INVALID", HttpStatus.BAD_REQUEST,
                    "DLQ payload failed validation", result.errors());
        }
        String idempotencyKey = resolveIdempotencyKey(request, resolved);
        if (request.dryRun()) {
            return new DlqRedriveResponse(resolved, request.partition(), request.offset(), true,
                    "DLQ_REDRIVE", "dry-run validation ok", idempotencyKey);
        }
        RetryJob job = createRetryJob(idempotencyKey, resolved, request.partition(), request.offset(), envelope.origin());
        try {
            processEnvelope(envelope);
            job.setStatus(RetryJobStatus.COMPLETED);
            retryJobRepository.save(job);
            auditService.record("DLQ_REDRIVE", null, null, request.reason(), userContext.username(),
                    null, true, resolved + ":" + request.partition() + ":" + request.offset(),
                    envelope.origin(), null, null);
            return new DlqRedriveResponse(resolved, request.partition(), request.offset(), false,
                    "DLQ_REDRIVE", "redrive completed", idempotencyKey);
        } catch (Exception e) {
            job.setStatus(RetryJobStatus.FAILED);
            job.setLastError(e.getMessage());
            retryJobRepository.save(job);
            auditService.record("DLQ_REDRIVE", null, null, request.reason(), userContext.username(),
                    null, false, resolved + ":" + request.partition() + ":" + request.offset(),
                    e.getMessage(), null, null);
            throw new OpsException("DLQ_REDRIVE_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                    "DLQ redrive failed", List.of(e.getMessage()));
        }
    }

    private RetryJob createRetryJob(String idempotencyKey,
                                    String topic,
                                    int partition,
                                    long offset,
                                    String origin) {
        RetryJob job = transactionTemplate.execute(txStatus -> {
            if (idempotencyKey != null && retryJobRepository.findByIdempotencyKey(idempotencyKey).isPresent()) {
                throw new OpsException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT,
                        "Redrive already processed for idempotency key " + idempotencyKey, List.of());
            }
            try {
                RetryJob retryJob = RetryJob.builder()
                        .fromStage("DLQ")
                        .toStage(origin)
                        .status(RetryJobStatus.RUNNING)
                        .scheduledFor(Instant.now())
                        .optionsJson(buildOptions(topic, partition, offset, origin))
                        .createdBy(userContext.username())
                        .idempotencyKey(idempotencyKey)
                        .build();
                return retryJobRepository.save(retryJob);
            } catch (DataIntegrityViolationException e) {
                throw new OpsException("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT,
                        "Redrive already processed for idempotency key " + idempotencyKey, List.of());
            }
        });
        if (job == null) {
            throw new OpsException("DLQ_REDRIVE_FAILED", HttpStatus.INTERNAL_SERVER_ERROR,
                    "DLQ redrive failed to create retry job", List.of());
        }
        return job;
    }

    private String buildOptions(String topic, int partition, long offset, String origin) {
        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("topic", topic);
            payload.put("partition", partition);
            payload.put("offset", offset);
            payload.put("origin", origin);
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            return "{\"topic\":\"" + topic + "\",\"partition\":" + partition + ",\"offset\":" + offset + "}";
        }
    }

    private void processEnvelope(DlqEnvelope envelope) {
        switch (envelope.origin()) {
            case "murex" -> redriveMurex(envelope);
            case "ack-processing" -> redriveAck(envelope);
            case "sdw-response" -> redriveSdwResponse(envelope);
            case "sdw-type-request" -> redriveSdwRequest(envelope);
            default -> throw new OpsException("DLQ_UNSUPPORTED_ORIGIN", HttpStatus.BAD_REQUEST,
                    "Unsupported DLQ origin " + envelope.origin(), List.of());
        }
    }

    private void redriveMurex(DlqEnvelope envelope) {
        JsonNode payload = normalizePayload(envelope.payload());
        String tradeId = requiredText(payload, "tradeId");
        long fileId = requiredLong(payload, "fileId");
        TradeRecord record = tradeRecordRepository.findByTradeId(tradeId)
                .orElseThrow(() -> new OpsException("TRADE_NOT_FOUND", HttpStatus.NOT_FOUND,
                        "Trade not found " + tradeId, List.of(tradeId)));
        if (record.getStatus() != TradeStatus.TYPE_READY && record.getStatus() != TradeStatus.MUREX_FAILED) {
            throw new OpsException("INVALID_STATE", HttpStatus.BAD_REQUEST,
                    "Trade not eligible for resend " + record.getStatus(), List.of(tradeId));
        }
        record.setLastError(null);
        workflow3SendStage.sendTrades(fileId, List.of(record));
    }

    private void redriveAck(DlqEnvelope envelope) {
        JsonNode payload = envelope.payload();
        String body = payload != null && payload.isTextual()
                ? payload.asText()
                : toJson(payload);
        kafkaAdapter.onAck(body);
    }

    private void redriveSdwResponse(DlqEnvelope envelope) {
        JsonNode payload = envelope.payload();
        String body = payload != null && payload.isTextual()
                ? payload.asText()
                : toJson(payload);
        sdwResponseListener.onResponse(body);
    }

    private void redriveSdwRequest(DlqEnvelope envelope) {
        JsonNode payload = normalizePayload(envelope.payload());
        String typeCode = requiredText(payload, "typeCode");
        String requestId = requiredText(payload, "requestId");
        long fileId = requiredLong(payload, "fileId");
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new OpsException("FILE_NOT_FOUND", HttpStatus.NOT_FOUND,
                        "File receipt not found " + fileId, List.of(String.valueOf(fileId))));
        sdwKafkaProducer.sendTypeRequest(typeCode, requestId, receipt);
    }

    private DlqEnvelope parseEnvelope(String message) {
        try {
            JsonNode root = objectMapper.readTree(message);
            String origin = root.has("origin") ? root.get("origin").asText() : null;
            JsonNode payload = root.get("payload");
            String error = root.has("error") ? root.get("error").asText() : null;
            return new DlqEnvelope(origin, payload, error, message);
        } catch (Exception e) {
            return new DlqEnvelope(null, null, e.getMessage(), message);
        }
    }

    private DlqMessageView toView(String topic, ConsumerRecord<String, String> record) {
        DlqEnvelope envelope = parseEnvelope(record.value());
        DlqMessageValidator.ValidationResult result = validator.validate(envelope);
        return new DlqMessageView(
                topic,
                record.partition(),
                record.offset(),
                record.key(),
                envelope.origin(),
                envelope.error(),
                envelope.payload(),
                result.valid(),
                result.errors(),
                envelope.raw()
        );
    }

    protected List<ConsumerRecord<String, String>> fetchTail(String topic, int limit) {
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerProps())) {
            List<TopicPartition> partitions = new ArrayList<>();
            consumer.partitionsFor(topic).forEach(info -> partitions.add(new TopicPartition(topic, info.partition())));
            if (partitions.isEmpty()) {
                return List.of();
            }
            consumer.assign(partitions);
            Map<TopicPartition, Long> endOffsets = consumer.endOffsets(partitions);
            int perPartition = Math.max(1, (int) Math.ceil(limit / (double) partitions.size()));
            for (TopicPartition partition : partitions) {
                long end = endOffsets.getOrDefault(partition, 0L);
                long start = Math.max(0, end - perPartition);
                consumer.seek(partition, start);
            }
            List<ConsumerRecord<String, String>> records = new ArrayList<>();
            int attempts = 0;
            while (records.size() < limit && attempts < 4) {
                ConsumerRecords<String, String> polled = consumer.poll(Duration.ofMillis(500));
                polled.forEach(records::add);
                attempts++;
            }
            return records;
        }
    }

    protected ConsumerRecord<String, String> fetchRecord(String topic, int partition, long offset) {
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerProps())) {
            TopicPartition tp = new TopicPartition(topic, partition);
            consumer.assign(List.of(tp));
            consumer.seek(tp, offset);
            ConsumerRecords<String, String> records = consumer.poll(Duration.ofSeconds(2));
            for (ConsumerRecord<String, String> record : records) {
                if (record.offset() == offset) {
                    return record;
                }
            }
            throw new OpsException("DLQ_RECORD_NOT_FOUND", HttpStatus.NOT_FOUND,
                    "DLQ record not found at offset " + offset, List.of());
        }
    }

    private Map<String, Object> consumerProps() {
        Map<String, Object> props = new HashMap<>(kafkaProperties.buildConsumerProperties());
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "ops-dlq-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        return props;
    }

    private String resolveTopic(String topic) {
        String dlq = topicsProperties.getDlq();
        if (topic == null || topic.isBlank() || "dlq".equalsIgnoreCase(topic)) {
            return dlq;
        }
        if (!dlq.equals(topic)) {
            throw new OpsException("DLQ_TOPIC_INVALID", HttpStatus.BAD_REQUEST,
                    "Only DLQ topic is supported: " + dlq, List.of(topic));
        }
        return topic;
    }

    private String resolveIdempotencyKey(DlqRedriveRequest request, String topic) {
        if (request.idempotencyKey() != null && !request.idempotencyKey().isBlank()) {
            return request.idempotencyKey();
        }
        return topic + ":" + request.partition() + ":" + request.offset();
    }

    private JsonNode normalizePayload(JsonNode payload) {
        if (payload == null) {
            throw new OpsException("DLQ_PAYLOAD_MISSING", HttpStatus.BAD_REQUEST, "payload missing", List.of());
        }
        if (payload.isTextual()) {
            try {
                return objectMapper.readTree(payload.asText());
            } catch (Exception e) {
                throw new OpsException("DLQ_PAYLOAD_INVALID", HttpStatus.BAD_REQUEST, "payload invalid JSON", List.of());
            }
        }
        return payload;
    }

    private String requiredText(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            throw new OpsException("DLQ_PAYLOAD_INVALID", HttpStatus.BAD_REQUEST,
                    "payload missing field " + field, List.of());
        }
        return node.get(field).asText();
    }

    private long requiredLong(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            throw new OpsException("DLQ_PAYLOAD_INVALID", HttpStatus.BAD_REQUEST,
                    "payload missing field " + field, List.of());
        }
        return node.get(field).asLong();
    }

    private String toJson(JsonNode payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new OpsException("DLQ_PAYLOAD_INVALID", HttpStatus.BAD_REQUEST, "payload invalid JSON", List.of());
        }
    }
}
