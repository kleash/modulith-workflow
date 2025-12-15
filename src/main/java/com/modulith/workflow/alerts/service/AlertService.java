package com.modulith.workflow.alerts.service;

import com.modulith.workflow.alerts.domain.Alert;
import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.domain.AlertStatus;
import com.modulith.workflow.alerts.repository.AlertRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);
    private final AlertRepository alertRepository;

    @Transactional
    public Alert createAlert(String type, AlertSeverity severity, String message, String correlationId, String context) {
        Alert alert = Alert.builder()
                .type(type)
                .severity(severity)
                .message(message)
                .correlationId(correlationId)
                .context(context)
                .status(AlertStatus.OPEN)
                .createdAt(Instant.now())
                .build();
        Alert saved = alertRepository.save(alert);
        log.warn("Alert created type={} severity={} correlation={} message={}", type, severity, correlationId, message);
        return saved;
    }

    @Transactional
    public Alert resolve(Long id) {
        Alert alert = alertRepository.findById(id).orElseThrow();
        alert.setStatus(AlertStatus.RESOLVED);
        alert.setResolvedAt(Instant.now());
        return alert;
    }

    @Transactional(readOnly = true)
    public List<Alert> getOpenAlerts() {
        return alertRepository.findByStatus(AlertStatus.OPEN);
    }

    @Transactional(readOnly = true)
    public List<Alert> findAll() {
        return alertRepository.findAll();
    }

    @Transactional(readOnly = true)
    public List<Alert> findBySeverity(AlertSeverity severity) {
        return alertRepository.findBySeverity(severity);
    }
}
