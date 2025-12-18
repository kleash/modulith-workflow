package com.modulith.workflow.workflows.w3.ops;

import com.modulith.workflow.platform.audit.ManualActionAuditService;
import com.modulith.workflow.platform.security.UserContext;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.workflows.domain.AckOverride;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.ops.ManualAckRequest;
import com.modulith.workflow.workflows.repository.AckOverrideRepository;
import com.modulith.workflow.workflows.orchestration.Workflow3AckCoordinator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class Workflow3AckOpsServiceTest {

    @Mock
    private TradeRecordRepository tradeRecordRepository;
    @Mock
    private AckOverrideRepository ackOverrideRepository;
    @Mock
    private Workflow3AckCoordinator ackCoordinator;
    @Mock
    private ManualActionAuditService auditService;
    @Mock
    private UserContext userContext;

    @Test
    void manualAckDryRunSkipsSideEffects() {
        Workflow3AckOpsService service = new Workflow3AckOpsService(
                tradeRecordRepository,
                ackOverrideRepository,
                ackCoordinator,
                auditService,
                userContext
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(1L)
                .workflow("workflow3")
                .status(FileStatus.AWAITING_ACKS)
                .build();
        TradeRecord record = TradeRecord.builder()
                .tradeId("T1")
                .status(TradeStatus.SENT_MUREX)
                .fileReceipt(receipt)
                .build();
        when(tradeRecordRepository.findByMxCorrelationIdForUpdate("T1")).thenReturn(Optional.of(record));

        service.manualAck(new ManualAckRequest("T1", "MUREX", "ACK", null, null, false, true, "dry-run"));

        verifyNoInteractions(ackOverrideRepository);
        verifyNoInteractions(ackCoordinator);
        verifyNoInteractions(auditService);
    }

    @Test
    void manualAckPersistsOverrideAndAppliesAck() {
        Workflow3AckOpsService service = new Workflow3AckOpsService(
                tradeRecordRepository,
                ackOverrideRepository,
                ackCoordinator,
                auditService,
                userContext
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(2L)
                .workflow("workflow3")
                .status(FileStatus.AWAITING_ACKS)
                .correlationId("corr-2")
                .build();
        TradeRecord record = TradeRecord.builder()
                .id(10L)
                .tradeId("T2")
                .status(TradeStatus.SENT_MUREX)
                .fileReceipt(receipt)
                .build();
        TradeRecord updated = TradeRecord.builder()
                .id(10L)
                .tradeId("T2")
                .status(TradeStatus.MUREX_ACKED)
                .fileReceipt(receipt)
                .build();
        when(tradeRecordRepository.findByMxCorrelationIdForUpdate("T2")).thenReturn(Optional.of(record));
        when(ackOverrideRepository.findByCorrelationIdAndTarget("T2", "MUREX")).thenReturn(Optional.empty());
        when(ackOverrideRepository.save(any(AckOverride.class))).thenAnswer(invocation -> {
            AckOverride saved = invocation.getArgument(0);
            saved.setId(55L);
            return saved;
        });
        when(tradeRecordRepository.findByTradeId("T2")).thenReturn(Optional.of(updated));
        when(userContext.username()).thenReturn("ops");

        service.manualAck(new ManualAckRequest("T2", "MUREX", "ACK", "manual", null, false, false, "reason"));

        verify(ackOverrideRepository).save(any(AckOverride.class));
        verify(ackCoordinator).handleAck("T2", "ACK", "manual");
        verify(auditService).record(eq("W3_ACK_INJECTED"), eq(2L), eq(10L), eq("reason"), eq("ops"),
                eq("corr-2"), eq(true), anyString(), anyString(), isNull(), isNull());
    }

    @Test
    void manualAckRejectsDuplicateOverride() {
        Workflow3AckOpsService service = new Workflow3AckOpsService(
                tradeRecordRepository,
                ackOverrideRepository,
                ackCoordinator,
                auditService,
                userContext
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(3L)
                .workflow("workflow3")
                .status(FileStatus.AWAITING_ACKS)
                .build();
        TradeRecord record = TradeRecord.builder()
                .tradeId("T3")
                .status(TradeStatus.SENT_MUREX)
                .fileReceipt(receipt)
                .build();
        when(tradeRecordRepository.findByMxCorrelationIdForUpdate("T3")).thenReturn(Optional.of(record));
        when(ackOverrideRepository.findByCorrelationIdAndTarget("T3", "MUREX"))
                .thenReturn(Optional.of(new AckOverride()));

        assertThatThrownBy(() -> service.manualAck(new ManualAckRequest(
                "T3", "MUREX", "ACK", null, null, false, false, "reason")))
                .isInstanceOf(com.modulith.workflow.platform.error.OpsException.class);
    }

    @Test
    void manualAckForceRequiresAdmin() {
        Workflow3AckOpsService service = new Workflow3AckOpsService(
                tradeRecordRepository,
                ackOverrideRepository,
                ackCoordinator,
                auditService,
                userContext
        );
        FileReceipt receipt = FileReceipt.builder()
                .id(4L)
                .workflow("workflow3")
                .status(FileStatus.AWAITING_ACKS)
                .correlationId("corr-4")
                .build();
        TradeRecord record = TradeRecord.builder()
                .id(12L)
                .tradeId("T4")
                .status(TradeStatus.SENT_MUREX)
                .fileReceipt(receipt)
                .build();
        when(tradeRecordRepository.findByMxCorrelationIdForUpdate("T4")).thenReturn(Optional.of(record));
        when(userContext.hasRole("OPS_ADMIN")).thenReturn(false);
        when(userContext.username()).thenReturn("ops");

        assertThatThrownBy(() -> service.manualAck(new ManualAckRequest(
                "T4", "MUREX", "ACK", null, null, true, false, "reason")))
                .isInstanceOf(com.modulith.workflow.platform.error.OpsException.class);
        verify(auditService).record(eq("W3_ACK_INJECTED"), eq(4L), eq(12L), eq("reason"), eq("ops"),
                eq("corr-4"), eq(false), anyString(), isNull(), isNull(), isNull());
    }
}
