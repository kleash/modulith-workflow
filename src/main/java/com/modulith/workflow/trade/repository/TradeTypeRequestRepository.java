package com.modulith.workflow.trade.repository;

import com.modulith.workflow.trade.domain.TradeTypeRequest;
import com.modulith.workflow.trade.domain.TradeTypeRequestStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface TradeTypeRequestRepository extends JpaRepository<TradeTypeRequest, Long> {
    Optional<TradeTypeRequest> findByTypeCode(String typeCode);
    Optional<TradeTypeRequest> findByRequestId(String requestId);
    List<TradeTypeRequest> findByStatus(TradeTypeRequestStatus status);
    List<TradeTypeRequest> findByStatusAndCreatedAtBefore(TradeTypeRequestStatus status, Instant before);
}
