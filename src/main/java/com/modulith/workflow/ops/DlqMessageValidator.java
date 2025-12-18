package com.modulith.workflow.ops;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

class DlqMessageValidator {

    private final ObjectMapper objectMapper;

    DlqMessageValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    ValidationResult validate(DlqEnvelope envelope) {
        List<String> errors = new ArrayList<>();
        if (envelope == null) {
            errors.add("payload missing");
            return new ValidationResult(false, errors);
        }
        String origin = envelope.origin();
        if (origin == null || origin.isBlank()) {
            errors.add("origin missing");
            return new ValidationResult(false, errors);
        }
        JsonNode payload = normalizePayload(envelope.payload(), errors);
        if (!errors.isEmpty()) {
            return new ValidationResult(false, errors);
        }
        switch (origin) {
            case "murex" -> validateMurexPayload(payload, errors);
            case "ack-processing" -> validateAckPayload(payload, errors);
            case "sdw-response" -> validateSdwResponsePayload(payload, errors);
            case "sdw-type-request" -> validateSdwRequestPayload(payload, errors);
            default -> errors.add("unsupported origin " + origin);
        }
        return new ValidationResult(errors.isEmpty(), errors);
    }

    private JsonNode normalizePayload(JsonNode payload, List<String> errors) {
        if (payload == null || payload.isNull()) {
            errors.add("payload missing");
            return null;
        }
        if (payload.isTextual()) {
            try {
                return objectMapper.readTree(payload.asText());
            } catch (Exception e) {
                errors.add("payload not valid JSON: " + e.getMessage());
                return payload;
            }
        }
        return payload;
    }

    private void validateMurexPayload(JsonNode payload, List<String> errors) {
        if (payload == null || !payload.isObject()) {
            errors.add("murex payload must be an object");
            return;
        }
        requireField(payload, "tradeId", errors);
        requireField(payload, "fileId", errors);
        requireField(payload, "correlationId", errors);
    }

    private void validateAckPayload(JsonNode payload, List<String> errors) {
        if (payload == null) {
            errors.add("ack payload missing");
            return;
        }
        if (payload.isArray()) {
            if (payload.isEmpty()) {
                errors.add("ack payload empty");
                return;
            }
            for (JsonNode node : payload) {
                requireField(node, "correlationId", errors);
                requireField(node, "status", errors);
            }
            return;
        }
        if (!payload.isObject()) {
            errors.add("ack payload must be object or array");
            return;
        }
        requireField(payload, "correlationId", errors);
        requireField(payload, "status", errors);
    }

    private void validateSdwResponsePayload(JsonNode payload, List<String> errors) {
        if (payload == null) {
            errors.add("sdw response payload missing");
            return;
        }
        if (payload.isArray()) {
            if (payload.isEmpty()) {
                errors.add("sdw response payload empty");
                return;
            }
            for (JsonNode node : payload) {
                requireField(node, "typeCode", errors);
                requireField(node, "status", errors);
            }
            return;
        }
        if (payload.has("responses") && payload.get("responses").isArray()) {
            if (payload.get("responses").isEmpty()) {
                errors.add("sdw response payload empty");
                return;
            }
            for (JsonNode node : payload.get("responses")) {
                requireField(node, "typeCode", errors);
                requireField(node, "status", errors);
            }
            return;
        }
        if (!payload.isObject()) {
            errors.add("sdw response payload must be object or array");
            return;
        }
        requireField(payload, "typeCode", errors);
        requireField(payload, "status", errors);
    }

    private void validateSdwRequestPayload(JsonNode payload, List<String> errors) {
        if (payload == null || !payload.isObject()) {
            errors.add("sdw request payload must be object");
            return;
        }
        requireField(payload, "typeCode", errors);
        requireField(payload, "requestId", errors);
    }

    private void requireField(JsonNode node, String field, List<String> errors) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            errors.add("missing field " + field);
        }
    }

    record ValidationResult(boolean valid, List<String> errors) {
    }
}
