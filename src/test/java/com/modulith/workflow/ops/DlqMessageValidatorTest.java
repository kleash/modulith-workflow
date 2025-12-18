package com.modulith.workflow.ops;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DlqMessageValidatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final DlqMessageValidator validator = new DlqMessageValidator(objectMapper);

    @Test
    void validatesMurexEnvelope() throws Exception {
        String message = "{\"origin\":\"murex\",\"payload\":{\"tradeId\":\"T1\",\"fileId\":12,\"correlationId\":\"T1\"}}";
        DlqEnvelope envelope = new DlqEnvelope("murex", objectMapper.readTree("{\"tradeId\":\"T1\",\"fileId\":12,\"correlationId\":\"T1\"}"), null, message);

        DlqMessageValidator.ValidationResult result = validator.validate(envelope);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
    }

    @Test
    void rejectsMissingFields() throws Exception {
        DlqEnvelope envelope = new DlqEnvelope("murex", objectMapper.readTree("{\"tradeId\":\"T1\"}"), null, "{}");

        DlqMessageValidator.ValidationResult result = validator.validate(envelope);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).isNotEmpty();
    }
}
