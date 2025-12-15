package com.modulith.workflow.workflows.delegate;

import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.activiti.engine.delegate.DelegateExecution;
import org.activiti.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

@Component("slaAlertDelegate")
@RequiredArgsConstructor
public class SlaAlertDelegate implements JavaDelegate {

    private final AlertService alertService;
    private final FileReceiptRepository fileReceiptRepository;

    @Override
    public void execute(DelegateExecution execution) {
        Long fileId = (Long) execution.getVariable("fileId");
        FileReceipt receipt = fileReceiptRepository.findById(fileId).orElse(null);
        if (receipt != null) {
            receipt.setStatus(FileStatus.SLA_BREACHED);
            alertService.createAlert("WORKFLOW1_SLA", AlertSeverity.CRITICAL,
                    "Workflow1 file not received before SLA", receipt.getCorrelationId(), "fileId=" + fileId);
        }
    }
}
