package com.modulith.workflow.trade.service;

import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.domain.TradeType;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.trade.repository.TradeTypeRepository;
import com.modulith.workflow.workflows.domain.FileReceipt;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TradeService {

    private static final Logger log = LoggerFactory.getLogger(TradeService.class);
    private final TradeTypeRepository tradeTypeRepository;
    private final TradeRecordRepository tradeRecordRepository;
    private final TransactionTemplate transactionTemplate;

    @Transactional
    public void upsertTradeTypes(List<TradeType> types) {
        for (TradeType type : types) {
            Optional<TradeType> existing = tradeTypeRepository.findByCode(type.getCode());
            if (existing.isPresent()) {
                TradeType t = existing.get();
                t.setDescription(type.getDescription());
                t.setSource(type.getSource());
                t.setReceivedAt(Instant.now());
            } else {
                type.setReceivedAt(Instant.now());
                tradeTypeRepository.save(type);
            }
        }
        log.info("Upserted {} trade types", types.size());
    }

    @Transactional
    public TradeRecord createTradeRecord(String tradeId,
                                         String typeCode,
                                         String payload,
                                         FileReceipt fileReceipt,
                                         boolean typeReady,
                                         String typeRequestId) {
        Optional<TradeRecord> existing = tradeRecordRepository.findByTradeId(tradeId);
        if (existing.isPresent()) {
            TradeRecord record = existing.get();
            if (typeReady && (record.getStatus() == TradeStatus.TYPE_PENDING || record.getStatus() == TradeStatus.TYPE_REQUESTED)) {
                record.setStatus(TradeStatus.TYPE_READY);
            }
            if (record.getFileReceipt() == null) {
                record.setFileReceipt(fileReceipt);
            }
            return record;
        }
        TradeRecord record = TradeRecord.builder()
                .tradeId(tradeId)
                .typeCode(typeCode)
                .payload(payload)
                .status(typeReady ? TradeStatus.TYPE_READY : TradeStatus.TYPE_PENDING)
                .fileReceipt(fileReceipt)
                .mxCorrelationId(tradeId)
                .typeRequestId(typeRequestId)
                .build();
        return tradeRecordRepository.save(record);
    }

    @Transactional
    public void markTypeRequested(String typeCode, String requestId) {
        tradeRecordRepository.findByTypeCodeAndStatusIn(
                        typeCode,
                        List.of(TradeStatus.TYPE_PENDING, TradeStatus.TYPE_REQUESTED))
                .forEach(record -> {
                    record.setTypeRequestId(requestId);
                    record.setStatus(TradeStatus.TYPE_REQUESTED);
                });
    }

    @Transactional
    public Set<Long> markTypeReady(String typeCode, String requestId) {
        Set<Long> fileIds = new HashSet<>();
        tradeRecordRepository.findByTypeCodeAndStatusIn(
                        typeCode,
                        List.of(TradeStatus.TYPE_PENDING, TradeStatus.TYPE_REQUESTED, TradeStatus.MUREX_FAILED))
                .forEach(record -> {
                    record.setStatus(TradeStatus.TYPE_READY);
                    record.setTypeRequestId(requestId);
                    record.setLastError(null);
                    if (record.getFileReceipt() != null) {
                        fileIds.add(record.getFileReceipt().getId());
                    }
                });
        return fileIds;
    }

    @Transactional
    public void markTypeFailed(String typeCode, String message) {
        tradeRecordRepository.findByTypeCodeAndStatusIn(
                        typeCode,
                        List.of(TradeStatus.TYPE_PENDING, TradeStatus.TYPE_REQUESTED))
                .forEach(record -> {
                    record.setStatus(TradeStatus.MUREX_FAILED);
                    record.setLastError(message);
                    record.setStatusMessage(message);
                });
    }

    @Transactional
    public void markSentToMurex(String tradeId, String correlationId) {
        tradeRecordRepository.findByTradeId(tradeId).ifPresent(record -> {
            if (record.getStatus() == TradeStatus.MUREX_ACKED || record.getStatus() == TradeStatus.EXPORTED) {
                return;
            }
            record.setStatus(TradeStatus.SENT_MUREX);
            record.setSentAt(Instant.now());
            record.setMxCorrelationId(correlationId);
        });
    }

    @Transactional
    public AckResult handleAck(String correlationId, String status, String message) {
        AckResult result = transactionTemplate.execute(txStatus ->
                tradeRecordRepository.findByMxCorrelationIdForUpdate(correlationId).map(record -> {
                    if (record.getAckedAt() != null && (record.getStatus() == TradeStatus.MUREX_ACKED
                            || record.getStatus() == TradeStatus.MUREX_FAILED
                            || record.getStatus() == TradeStatus.EXPORTED)) {
                        return new AckResult(record, false);
                    }
                    boolean ack = "ACK".equalsIgnoreCase(status) || "OK".equalsIgnoreCase(status);
                    if (ack) {
                        record.setStatus(TradeStatus.MUREX_ACKED);
                        record.setLastError(null);
                    } else {
                        record.setStatus(TradeStatus.MUREX_FAILED);
                        record.setLastError(message);
                    }
                    record.setStatusMessage(message);
                    record.setAckedAt(Instant.now());
                    return new AckResult(record, true);
                }).orElse(new AckResult(null, false)));
        return result != null ? result : new AckResult(null, false);
    }

    @Transactional
    public void markExported(List<TradeRecord> trades, String batchId) {
        Instant now = Instant.now();
        trades.forEach(record -> {
            record.setExportedAt(now);
            record.setExportBatchId(batchId);
            record.setStatus(TradeStatus.EXPORTED);
        });
        tradeRecordRepository.saveAll(trades);
    }

    @Transactional(readOnly = true)
    public Set<String> missingTypes(Set<String> typeCodes) {
        Set<String> existing = tradeTypeRepository.findAll().stream()
                .map(TradeType::getCode)
                .collect(Collectors.toSet());
        return typeCodes.stream()
                .filter(code -> !existing.contains(code))
                .collect(Collectors.toSet());
    }

    @Transactional(readOnly = true)
    public List<TradeRecord> list() {
        return tradeRecordRepository.findAll();
    }

    @Transactional(readOnly = true)
    public List<TradeRecord> findByTradeIds(List<String> tradeIds) {
        return tradeRecordRepository.findByTradeIdIn(tradeIds);
    }

    @Transactional(readOnly = true)
    public List<TradeRecord> findByCorrelationIds(List<String> correlationIds) {
        return tradeRecordRepository.findByMxCorrelationIdIn(correlationIds);
    }

    @Transactional
    public void markFailed(String tradeId, String reason) {
        tradeRecordRepository.findByTradeId(tradeId).ifPresent(record -> {
            record.setStatus(TradeStatus.MUREX_FAILED);
            record.setStatusMessage(reason);
            record.setLastError(reason);
        });
    }

    public record AckResult(TradeRecord record, boolean applied) {
    }
}
