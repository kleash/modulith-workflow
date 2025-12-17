package com.modulith.workflow.trade.repository;

import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TradeRecordRepository extends JpaRepository<TradeRecord, Long> {
    Optional<TradeRecord> findByTradeId(String tradeId);
    List<TradeRecord> findByStatus(TradeStatus status);
    List<TradeRecord> findByTradeIdIn(Iterable<String> tradeIds);
    Optional<TradeRecord> findByMxCorrelationId(String correlationId);
    List<TradeRecord> findByMxCorrelationIdIn(Iterable<String> correlationIds);
    List<TradeRecord> findByFileReceipt_Id(Long fileId);
    long countByFileReceipt_IdAndStatus(Long fileId, TradeStatus status);
    List<TradeRecord> findByFileReceipt_IdAndStatusIn(Long fileId, Iterable<TradeStatus> statuses);
    List<TradeRecord> findByTypeCodeAndStatusIn(String typeCode, Iterable<TradeStatus> statuses);
    long countByFileReceipt_IdAndStatusIn(Long fileId, Iterable<TradeStatus> statuses);
}
