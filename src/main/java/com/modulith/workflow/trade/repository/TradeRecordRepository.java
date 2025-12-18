package com.modulith.workflow.trade.repository;

import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import javax.persistence.LockModeType;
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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = "fileReceipt")
    @Query("select tr from TradeRecord tr where tr.mxCorrelationId = :correlationId")
    Optional<TradeRecord> findByMxCorrelationIdForUpdate(@Param("correlationId") String correlationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = "fileReceipt")
    @Query("select tr from TradeRecord tr where tr.tradeId in :tradeIds")
    List<TradeRecord> findByTradeIdInForUpdate(@Param("tradeIds") Iterable<String> tradeIds);
}
