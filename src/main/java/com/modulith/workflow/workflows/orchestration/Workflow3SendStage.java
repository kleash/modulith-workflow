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

@Component
@RequiredArgsConstructor
public class Workflow3SendStage {

    private final KafkaAdapter kafkaAdapter;
    private final TradeRecordRepository tradeRecordRepository;
    private final FileReceiptRepository fileReceiptRepository;

    public void sendTrades(Long fileId) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new IllegalArgumentException("File receipt not found " + fileId));
        List<TradeRecord> records = tradeRecordRepository.findByFileReceipt_Id(fileId);
        for (TradeRecord record : records) {
            if (TradeStatus.ACKED.equals(record.getStatus()) || TradeStatus.SENT.equals(record.getStatus())) {
                continue;
            }
            kafkaAdapter.sendTrade(record, fileId);
        }
        receipt.setStatus(FileStatus.ACK_PENDING);
        fileReceiptRepository.save(receipt);
    }
}
