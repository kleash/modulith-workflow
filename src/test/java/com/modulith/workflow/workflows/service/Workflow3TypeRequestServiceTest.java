package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.kafka.SdwKafkaProducer;
import com.modulith.workflow.trade.domain.TradeTypeRequest;
import com.modulith.workflow.trade.domain.TradeTypeRequestStatus;
import com.modulith.workflow.trade.repository.TradeTypeRequestRepository;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class Workflow3TypeRequestServiceTest {

    @Mock
    private TradeTypeRequestRepository tradeTypeRequestRepository;
    @Mock
    private TradeService tradeService;
    @Mock
    private AlertService alertService;
    @Mock
    private SdwKafkaProducer sdwKafkaProducer;
    @Mock
    private ArtifactService artifactService;

    private Workflow3TypeRequestService service;
    private WorkflowProperties properties;

    @BeforeEach
    void setup() {
        properties = new WorkflowProperties();
        properties.getWorkflow3().setTypeRequestTimeoutSeconds(5);
        service = new Workflow3TypeRequestService(tradeTypeRequestRepository, tradeService, alertService, properties, sdwKafkaProducer, artifactService);
    }

    @Test
    void requestsMissingTypesAndMarksTrades() {
        FileReceipt receipt = FileReceipt.builder().id(10L).correlationId("corr").build();
        when(tradeTypeRequestRepository.findByTypeCode("EQ")).thenReturn(Optional.empty());
        ArgumentCaptor<TradeTypeRequest> captor = ArgumentCaptor.forClass(TradeTypeRequest.class);

        Map<String, String> result = service.requestMissingTypes(Set.of("EQ"), receipt);

        assertThat(result).containsKey("EQ");
        verify(tradeTypeRequestRepository).save(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(TradeTypeRequestStatus.REQUESTED);
        verify(tradeService).markTypeRequested(eq("EQ"), anyString());
        verify(sdwKafkaProducer).sendTypeRequest(eq("EQ"), anyString(), eq(receipt));
    }

    @Test
    void timeoutPendingRequestsRaisesAlertAndMarksFailed() {
        TradeTypeRequest pending = TradeTypeRequest.builder()
                .typeCode("FX")
                .requestId("req-1")
                .status(TradeTypeRequestStatus.REQUESTED)
                .createdAt(Instant.now().minusSeconds(60))
                .build();
        when(tradeTypeRequestRepository.findByStatusAndCreatedAtBefore(eq(TradeTypeRequestStatus.REQUESTED), any()))
                .thenReturn(List.of(pending));

        service.timeoutPendingRequests();

        verify(tradeTypeRequestRepository).save(pending);
        assertThat(pending.getStatus()).isEqualTo(TradeTypeRequestStatus.FAILED);
        verify(tradeService).markTypeFailed("FX", "SDW timeout after 5s");
        verify(alertService).createAlert(eq("WORKFLOW3_SDW_TIMEOUT"), eq(AlertSeverity.WARNING), contains("FX"), eq("req-1"), eq("workflow3"));
    }

    @Test
    void handleResponseFailureCreatesAlert() {
        TradeTypeRequest existing = TradeTypeRequest.builder()
                .typeCode("IRS")
                .requestId("req-2")
                .createdAt(Instant.now())
                .status(TradeTypeRequestStatus.REQUESTED)
                .build();
        when(tradeTypeRequestRepository.findByTypeCode("IRS")).thenReturn(Optional.of(existing));
        Workflow3TypeRequestService.TypeResponse response =
                new Workflow3TypeRequestService.TypeResponse("req-2", "IRS", "FAIL", "bad", null);

        service.handleResponses(List.of(response));

        verify(tradeTypeRequestRepository).save(existing);
        assertThat(existing.getStatus()).isEqualTo(TradeTypeRequestStatus.FAILED);
        verify(tradeService).markTypeFailed("IRS", "bad");
        verify(alertService).createAlert(eq("WORKFLOW3_SDW_FAIL"), eq(AlertSeverity.CRITICAL), contains("IRS"), eq("req-2"), eq("workflow3"));
    }
}
