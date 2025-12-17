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

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TradeService {

    private static final Logger log = LoggerFactory.getLogger(TradeService.class);
    private final TradeTypeRepository tradeTypeRepository;
    private final TradeRecordRepository tradeRecordRepository;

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
    public TradeRecord createTradeRecord(String tradeId, String typeCode, String payload, FileReceipt fileReceipt) {
        Optional<TradeRecord> existing = tradeRecordRepository.findByTradeId(tradeId);
        if (existing.isPresent()) {
            return existing.get();
        }
        TradeRecord record = TradeRecord.builder()
                .tradeId(tradeId)
                .typeCode(typeCode)
                .payload(payload)
                .status(TradeStatus.PENDING_ENRICHMENT)
                .fileReceipt(fileReceipt)
                .mxCorrelationId(tradeId)
                .build();
        return tradeRecordRepository.save(record);
    }

    @Transactional
    public void markSent(String tradeId, String correlationId) {
        tradeRecordRepository.findByTradeId(tradeId).ifPresent(record -> {
            record.setStatus(TradeStatus.SENT);
            record.setSentAt(Instant.now());
            record.setMxCorrelationId(correlationId);
        });
    }

    @Transactional
    public TradeRecord handleAck(String correlationId, String status, String message) {
        return tradeRecordRepository.findByMxCorrelationId(correlationId).map(record -> {
            if ("ACK".equalsIgnoreCase(status) || "OK".equalsIgnoreCase(status)) {
                record.setStatus(TradeStatus.ACKED);
            } else {
                record.setStatus(TradeStatus.FAILED);
            }
            record.setStatusMessage(message);
            record.setAckedAt(Instant.now());
            // Touch association so the file id remains accessible after the transaction ends
            if (record.getFileReceipt() != null) {
                record.getFileReceipt().getId();
            }
            return record;
        }).orElse(null);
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
            record.setStatus(TradeStatus.FAILED);
            record.setStatusMessage(reason);
        });
    }
}
