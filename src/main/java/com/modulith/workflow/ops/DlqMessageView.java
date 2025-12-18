package com.modulith.workflow.ops;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

public record DlqMessageView(String topic,
                             int partition,
                             long offset,
                             String key,
                             String origin,
                             String error,
                             JsonNode payload,
                             boolean valid,
                             List<String> validationErrors,
                             String raw) {
}
