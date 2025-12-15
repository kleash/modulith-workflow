package com.modulith.workflow.sdw;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class SdwClientTest {

    private MockRestServiceServer server;
    private SdwClient sdwClient;

    @BeforeEach
    void setUp() {
        RestTemplate restTemplate = new RestTemplateBuilder().build();
        server = MockRestServiceServer.createServer(restTemplate);
        SdwProperties props = new SdwProperties();
        props.setBaseUrl("http://localhost:8088");
        sdwClient = new SdwClient(restTemplate, props);
    }

    @Test
    void returnsTrueOnOkResponse() {
        server.expect(requestTo("http://localhost:8088/api/trade-types/bulk"))
                .andRespond(withSuccess("{\"status\":\"OK\"}", MediaType.APPLICATION_JSON));

        boolean ok = sdwClient.requestTradeTypes(Set.of("EQ", "FI"));

        assertThat(ok).isTrue();
        server.verify();
    }

    @Test
    void returnsFalseOnFailure() {
        server.expect(requestTo("http://localhost:8088/api/trade-types/bulk"))
                .andRespond(withServerError());

        boolean ok = sdwClient.requestTradeTypes(Set.of("BAD"));

        assertThat(ok).isFalse();
        server.verify();
    }
}
