package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class Workflow1StagePoll {

    private static final Logger log = LoggerFactory.getLogger(Workflow1StagePoll.class);
    private final WorkflowProperties properties;
    private final FilePoller filePoller;
    private final AlertService alertService;
    private final FileReceiptRepository fileReceiptRepository;

    private LocalDate lastSlaAlertDate;

    public Optional<Path> poll() {
        Optional<Path> file = filePoller.poll(properties.getWorkflow1());
        if (file.isEmpty()) {
            maybeAlertSla();
        }
        return file;
    }

    private void maybeAlertSla() {
        String slaTime = properties.getWorkflow1().getSlaTime();
        if (slaTime == null || slaTime.isBlank()) {
            return;
        }
        LocalDate today = LocalDate.now();
        if (lastSlaAlertDate != null && lastSlaAlertDate.equals(today)) {
            return;
        }
        LocalTime sla = LocalTime.parse(slaTime);
        LocalDateTime now = LocalDateTime.now();
        if (now.toLocalTime().isBefore(sla)) {
            return;
        }
        var startOfDay = today.atStartOfDay(ZoneId.systemDefault()).toInstant();
        boolean seen = !fileReceiptRepository.findBySourceSystemAndReceivedAtAfter("SDW", startOfDay).isEmpty();
        if (seen) {
            return;
        }
        alertService.createAlert("WORKFLOW1_SLA", AlertSeverity.CRITICAL,
                "No SDW file received by SLA " + slaTime, null, "workflow1");
        lastSlaAlertDate = today;
        log.warn("Workflow1 SLA breached, no file received by {}", slaTime);
    }
}
