package com.modulith.workflow.workflows.orchestration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.modulith.workflow.kafka.KafkaAdapter;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.workflows.domain.ArtifactStage;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.ArtifactService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
@RequiredArgsConstructor
public class Workflow3SendStage {

    private static final Logger log = LoggerFactory.getLogger(Workflow3SendStage.class);
    private final KafkaAdapter kafkaAdapter;
    private final TradeRecordRepository tradeRecordRepository;
    private final FileReceiptRepository fileReceiptRepository;
    private final ArtifactService artifactService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public void sendTrades(Long fileId) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new IllegalArgumentException("File receipt not found " + fileId));
        List<TradeRecord> ready = tradeRecordRepository.findByFileReceipt_IdAndStatusIn(
                fileId, Set.of(TradeStatus.TYPE_READY));
        sendTrades(fileId, ready);
    }

    public void sendTrades(Long fileId, List<TradeRecord> trades) {
        if (trades == null || trades.isEmpty()) {
            return;
        }
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new IllegalArgumentException("File receipt not found " + fileId));
        storeKafkaPayload(receipt, trades);
        for (TradeRecord record : trades) {
            kafkaAdapter.sendTrade(record, fileId);
        }
        receipt.setRecordsSent(receipt.getRecordsSent() + trades.size());
        if (!FileStatus.PARTIAL_EXPORTED.equals(receipt.getStatus()) && !FileStatus.EXPORTED.equals(receipt.getStatus())) {
            receipt.setStatus(FileStatus.AWAITING_ACKS);
        }
        fileReceiptRepository.save(receipt);
    }

    private void storeKafkaPayload(FileReceipt receipt, List<TradeRecord> ready) {
        try {
            List<Map<String, Object>> payloads = ready.stream().map(record -> Map.<String, Object>of(
                    "tradeId", record.getTradeId(),
                    "typeCode", record.getTypeCode(),
                    "payload", record.getPayload(),
                    "fileId", receipt.getId(),
                    "correlationId", record.getMxCorrelationId(),
                    "version", 1
            )).toList();
            byte[] data = objectMapper.writeValueAsBytes(payloads);
            artifactService.storeArtifactBytes(
                    receipt,
                    ArtifactStage.KAFKA_PAYLOAD,
                    data,
                    "workflow3/kafka",
                    receipt.getFileName() + ".kafka.json",
                    "application/json",
                    false);
        } catch (Exception e) {
            log.warn("Failed to store Kafka payload artifact for file {}", receipt.getId(), e);
        }
    }
}
