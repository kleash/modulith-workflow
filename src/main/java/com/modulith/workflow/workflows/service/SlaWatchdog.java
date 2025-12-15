package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SlaWatchdog {

    private static final Logger log = LoggerFactory.getLogger(SlaWatchdog.class);
    private final WorkflowProperties properties;
    private final FileReceiptRepository fileReceiptRepository;
    private final AlertService alertService;

    // Run slightly after SLA time to catch missing files
    @Scheduled(cron = "0 5 8 * * *")
    public void checkWorkflow1Sla() {
        String sla = properties.getWorkflow1().getSlaTime();
        ZonedDateTime startOfDay = LocalDate.now().atStartOfDay(ZoneId.systemDefault());
        List<FileReceipt> receipts = fileReceiptRepository.findBySourceSystemAndReceivedAtAfter("SDW", startOfDay.toInstant());
        if (receipts.isEmpty()) {
            alertService.createAlert("WORKFLOW1_SLA", AlertSeverity.CRITICAL,
                    "No SDW file received by SLA " + sla, null, "workflow1");
            log.warn("SLA breach detected for workflow1");
        }
    }
}
