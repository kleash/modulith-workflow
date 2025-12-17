package com.modulith.workflow.workflows.service;

import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.WorkflowStatusSummary;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class WorkflowMonitorService {

    private final FileReceiptRepository fileReceiptRepository;

    @Transactional(readOnly = true)
    public List<FileReceipt> listFiles() {
        return fileReceiptRepository.findAll();
    }

    @Transactional(readOnly = true)
    public List<WorkflowStatusSummary> summarize() {
        Map<String, List<FileReceipt>> grouped = fileReceiptRepository.findAll()
                .stream()
                .collect(Collectors.groupingBy(FileReceipt::getWorkflow));
        return grouped.entrySet().stream()
                .map(entry -> summarize(entry.getKey(), entry.getValue()))
                .sorted((a, b) -> a.getWorkflow().compareToIgnoreCase(b.getWorkflow()))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public FileReceipt findFile(Long id) {
        return fileReceiptRepository.findById(id).orElseThrow();
    }

    private WorkflowStatusSummary summarize(String workflow, List<FileReceipt> receipts) {
        long acked = receipts.stream()
                .filter(r -> FileStatus.ACKED.equals(r.getStatus()) || FileStatus.EXPORTED.equals(r.getStatus()))
                .count();
        long parsed = receipts.stream().filter(r -> FileStatus.PARSED.equals(r.getStatus())).count();
        long sent = receipts.stream().filter(r -> FileStatus.SENT.equals(r.getStatus()) || FileStatus.TRANSFORMED.equals(r.getStatus())).count();
        long ackPending = receipts.stream().filter(r ->
                        FileStatus.ACK_PENDING.equals(r.getStatus())
                                || FileStatus.AWAITING_ACKS.equals(r.getStatus())
                                || FileStatus.EXPORT_PENDING.equals(r.getStatus()))
                .count();
        long failed = receipts.stream().filter(r -> FileStatus.FAILED.equals(r.getStatus())).count();
        long slaBreached = receipts.stream().filter(r -> FileStatus.SLA_BREACHED.equals(r.getStatus())).count();
        long pending = receipts.stream()
                .filter(r -> r.getStatus() == FileStatus.RECEIVED
                        || r.getStatus() == FileStatus.STORED
                        || r.getStatus() == FileStatus.ACK_PENDING
                        || r.getStatus() == FileStatus.TRADES_READY
                        || r.getStatus() == FileStatus.AWAITING_ACKS
                        || r.getStatus() == FileStatus.EXPORT_PENDING
                        || r.getStatus() == FileStatus.PARTIAL_EXPORTED)
                .count();
        long processedRecords = receipts.stream()
                .map(FileReceipt::getRecordsProcessed)
                .filter(java.util.Objects::nonNull)
                .mapToLong(Integer::longValue)
                .sum();
        long failedRecords = receipts.stream()
                .map(FileReceipt::getRecordsFailed)
                .filter(java.util.Objects::nonNull)
                .mapToLong(Integer::longValue)
                .sum();
        long completed = acked + parsed + sent;
        return WorkflowStatusSummary.builder()
                .workflow(workflow)
                .total(receipts.size())
                .completed(completed)
                .pending(pending)
                .failed(failed)
                .slaBreached(slaBreached)
                .acked(acked)
                .parsed(parsed)
                .ackPending(ackPending)
                .processedRecords(processedRecords)
                .failedRecords(failedRecords)
                .build();
    }
}
