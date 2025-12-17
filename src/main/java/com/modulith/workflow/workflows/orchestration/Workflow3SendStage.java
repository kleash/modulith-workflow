package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.kafka.KafkaAdapter;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class Workflow3SendStage {

    private final KafkaAdapter kafkaAdapter;
    private final TradeRecordRepository tradeRecordRepository;
    private final FileReceiptRepository fileReceiptRepository;

    public void sendTrades(Long fileId) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new IllegalArgumentException("File receipt not found " + fileId));
        List<TradeRecord> ready = tradeRecordRepository.findByFileReceipt_IdAndStatusIn(
                fileId, Set.of(TradeStatus.TYPE_READY));
        if (ready.isEmpty()) {
            return;
        }
        for (TradeRecord record : ready) {
            kafkaAdapter.sendTrade(record, fileId);
        }
        receipt.setRecordsSent(receipt.getRecordsSent() + ready.size());
        if (!FileStatus.PARTIAL_EXPORTED.equals(receipt.getStatus()) && !FileStatus.EXPORTED.equals(receipt.getStatus())) {
            receipt.setStatus(FileStatus.AWAITING_ACKS);
        }
        fileReceiptRepository.save(receipt);
    }
}
