package com.modulith.workflow.sdw;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class SdwClient {

    private static final Logger log = LoggerFactory.getLogger(SdwClient.class);
    private final RestTemplate sdwRestTemplate;
    private final SdwProperties properties;

    public boolean requestTradeTypes(Set<String> codes) {
        if (codes == null || codes.isEmpty()) {
            return true;
        }
        if (properties.getBaseUrl() != null && properties.getBaseUrl().startsWith("noop")) {
            log.info("Skipping SDW call (noop) for codes {}", codes);
            return true;
        }
        String url = UriComponentsBuilder.fromHttpUrl(properties.getBaseUrl())
                .path("/api/trade-types/bulk")
                .toUriString();
        try {
            ResponseEntity<Response> response = sdwRestTemplate.postForEntity(
                    url,
                    Collections.singletonMap("codes", codes),
                    Response.class);
            boolean ok = response.getStatusCode().is2xxSuccessful()
                    && response.getBody() != null
                    && "OK".equalsIgnoreCase(response.getBody().status());
            if (ok) {
                log.info("SDW returned OK for codes {}", codes);
            } else {
                log.warn("SDW responded with non-OK for {} status={} body={}",
                        codes, response.getStatusCode(), response.getBody());
            }
            return ok;
        } catch (Exception e) {
            log.error("Failed calling SDW for codes {}", codes, e);
            return false;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Response(String status, Map<String, Object> payload) {
    }
}
