package com.modulith.workflow.api;

import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/fide")
@RequiredArgsConstructor
public class FideAckController {

    private static final Logger log = LoggerFactory.getLogger(FideAckController.class);

    @PostMapping("/ack")
    public ResponseEntity<Void> ack(@RequestBody AckPayload payload) {
        log.info("Received Fide ack callback {}", payload);
        return ResponseEntity.ok().build();
    }

    @Data
    public static class AckPayload {
        private String fileId;
        private Object tradeAcks;
    }
}
