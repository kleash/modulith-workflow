package com.modulith.workflow.ops;

import com.fasterxml.jackson.databind.JsonNode;

record DlqEnvelope(String origin, JsonNode payload, String error, String raw) {
}
