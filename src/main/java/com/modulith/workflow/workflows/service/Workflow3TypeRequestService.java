package com.modulith.workflow.workflows.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.kafka.SdwKafkaProducer;
import com.modulith.workflow.trade.domain.TradeType;
import com.modulith.workflow.trade.domain.TradeTypeRequest;
import com.modulith.workflow.trade.domain.TradeTypeRequestStatus;
import com.modulith.workflow.trade.repository.TradeTypeRequestRepository;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.FileReceipt;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class Workflow3TypeRequestService {

    private static final Logger log = LoggerFactory.getLogger(Workflow3TypeRequestService.class);
    private final TradeTypeRequestRepository tradeTypeRequestRepository;
    private final TradeService tradeService;
    private final AlertService alertService;
    private final WorkflowProperties workflowProperties;
    private final SdwKafkaProducer sdwKafkaProducer;
    private final ArtifactService artifactService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Transactional
    public Map<String, String> requestMissingTypes(Set<String> missing, FileReceipt receipt) {
        Map<String, String> requests = new HashMap<>();
        if (missing == null || missing.isEmpty()) {
            return requests;
        }
        for (String code : missing) {
            TradeTypeRequest request = tradeTypeRequestRepository.findByTypeCode(code)
                    .orElse(TradeTypeRequest.builder()
                            .typeCode(code)
                            .createdAt(Instant.now())
                            .status(TradeTypeRequestStatus.REQUESTED)
                            .build());
            if (request.getRequestId() == null || request.getRequestId().isEmpty()) {
                request.setRequestId(UUID.randomUUID().toString());
            }
            request.setStatus(TradeTypeRequestStatus.REQUESTED);
            tradeTypeRequestRepository.save(request);
            tradeService.markTypeRequested(code, request.getRequestId());
            sdwKafkaProducer.sendTypeRequest(code, request.getRequestId(), receipt);
            requests.put(code, request.getRequestId());
        }
        storeTypeRequestArtifact(receipt, requests);
        log.info("Requested {} missing trade types from SDW for file {}", missing.size(), receipt.getId());
        return requests;
    }

    @Transactional
    public Set<Long> handleResponses(List<TypeResponse> responses) {
        Set<Long> fileIds = new HashSet<>();
        for (TypeResponse response : responses) {
            fileIds.addAll(handleResponse(response));
        }
        return fileIds;
    }

    @Transactional
    public void timeoutPendingRequests() {
        int timeoutSeconds = Optional.ofNullable(workflowProperties.getWorkflow3().getTypeRequestTimeoutSeconds()).orElse(30);
        if (timeoutSeconds <= 0) {
            return;
        }
        Instant cutoff = Instant.now().minusSeconds(timeoutSeconds);
        List<TradeTypeRequest> pending = tradeTypeRequestRepository.findByStatusAndCreatedAtBefore(
                TradeTypeRequestStatus.REQUESTED, cutoff);
        for (TradeTypeRequest request : pending) {
            request.setStatus(TradeTypeRequestStatus.FAILED);
            String msg = "SDW timeout after " + timeoutSeconds + "s";
            request.setMessage(msg);
            tradeTypeRequestRepository.save(request);
            tradeService.markTypeFailed(request.getTypeCode(), msg);
            alertService.createAlert(
                    "WORKFLOW3_SDW_TIMEOUT",
                    AlertSeverity.WARNING,
                    "Timed out waiting for SDW trade type " + request.getTypeCode(),
                    request.getRequestId(),
                    "workflow3");
        }
    }

    private Set<Long> handleResponse(TypeResponse response) {
        String typeCode = response.typeCode();
        if (typeCode == null || typeCode.isEmpty()) {
            return Collections.emptySet();
        }
        TradeTypeRequest request = tradeTypeRequestRepository.findByTypeCode(typeCode)
                .orElse(TradeTypeRequest.builder()
                        .typeCode(typeCode)
                        .createdAt(Instant.now())
                        .build());
        if (response.requestId() != null && !response.requestId().isEmpty()) {
            request.setRequestId(response.requestId());
        }
        request.setLastResponseAt(Instant.now());
        if (isOk(response.status())) {
            request.setStatus(TradeTypeRequestStatus.READY);
            tradeTypeRequestRepository.save(request);
            TradeType type = TradeType.builder()
                    .code(typeCode)
                    .description(Optional.ofNullable(response.description()).orElse("SDW-enriched " + typeCode))
                    .source("SDW")
                    .receivedAt(Instant.now())
                    .build();
            tradeService.upsertTradeTypes(List.of(type));
            Set<Long> fileIds = tradeService.markTypeReady(typeCode, request.getRequestId());
            log.info("SDW returned type {} requestId={} impacting files {}", typeCode, request.getRequestId(), fileIds);
            return fileIds;
        }
        request.setStatus(TradeTypeRequestStatus.FAILED);
        request.setMessage(response.message());
        tradeTypeRequestRepository.save(request);
        tradeService.markTypeFailed(typeCode, response.message());
        alertService.createAlert(
                "WORKFLOW3_SDW_FAIL",
                AlertSeverity.CRITICAL,
                "SDW failed type " + typeCode + ": " + response.message(),
                request.getRequestId(),
                "workflow3");
        return Collections.emptySet();
    }

    private boolean isOk(String status) {
        return status != null && ("OK".equalsIgnoreCase(status) || "ACK".equalsIgnoreCase(status));
    }

    private void storeTypeRequestArtifact(FileReceipt receipt, Map<String, String> requests) {
        if (requests.isEmpty()) {
            return;
        }
        try {
            Map<String, Object> payload = Map.of(
                    "fileId", receipt.getId(),
                    "requests", requests.entrySet().stream()
                            .map(entry -> Map.of("typeCode", entry.getKey(), "requestId", entry.getValue()))
                            .toList()
            );
            byte[] data = objectMapper.writeValueAsBytes(payload);
            artifactService.storeArtifactBytes(
                    receipt,
                    ArtifactStage.TYPE_REQUESTS,
                    data,
                    "workflow3/type-requests",
                    receipt.getFileName() + ".type-requests.json",
                    "application/json",
                    false);
        } catch (Exception e) {
            log.warn("Failed to store type request artifact for file {}", receipt.getId(), e);
        }
    }

    public record TypeResponse(String requestId, String typeCode, String status, String message, String description) {
    }
}
