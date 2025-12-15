package com.modulith.workflow.fide;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

@Component
public class FideApiClient {

    private static final Logger log = LoggerFactory.getLogger(FideApiClient.class);
    private final RestTemplate restTemplate = new RestTemplate();

    @Value("${workflow.workflow3.fide-api.base-url:http://localhost:8081}")
    private String baseUrl;

    public boolean sendAck(Map<String, Object> payload) {
        if (baseUrl.startsWith("noop")) {
            log.info("Skipping Fide ack (noop) with {}", payload);
            return true;
        }
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(payload, headers);
            restTemplate.postForEntity(baseUrl + "/api/ack", entity, Void.class);
            log.info("Sent ack to Fide API with {}", payload);
            return true;
        } catch (Exception e) {
            log.error("Failed to send ack to Fide", e);
            return false;
        }
    }
}
