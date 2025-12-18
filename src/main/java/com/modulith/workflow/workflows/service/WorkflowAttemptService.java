package com.modulith.workflow.workflows.service;

import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
@RequiredArgsConstructor
public class WorkflowAttemptService {

    private final FileReceiptRepository fileReceiptRepository;

    @Transactional
    public FileReceipt nextAttempt(Long fileId) {
        FileReceipt receipt = fileReceiptRepository.findById(fileId)
                .orElseThrow(() -> new IllegalArgumentException("File receipt not found " + fileId));
        return nextAttempt(receipt);
    }

    @Transactional
    public FileReceipt nextAttempt(FileReceipt receipt) {
        int current = Optional.ofNullable(receipt.getAttempt()).orElse(1);
        receipt.setAttempt(current + 1);
        return fileReceiptRepository.save(receipt);
    }
}
