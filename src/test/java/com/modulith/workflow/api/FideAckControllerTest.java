package com.modulith.workflow.api;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

class FideAckControllerTest {

    @Test
    void ackEndpointAcceptsPayload() {
        FideAckController controller = new FideAckController();
        FideAckController.AckPayload payload = new FideAckController.AckPayload();
        payload.setFileId("123");
        payload.setTradeAcks(java.util.Collections.emptyList());

        ResponseEntity<Void> response = controller.ack(payload);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(payload.getFileId()).isEqualTo("123");
    }
}
