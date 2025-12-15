package com.modulith.workflow.alerts.repository;

import com.modulith.workflow.alerts.domain.Alert;
import com.modulith.workflow.alerts.domain.AlertStatus;
import com.modulith.workflow.alerts.domain.AlertSeverity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AlertRepository extends JpaRepository<Alert, Long> {
    List<Alert> findByStatus(AlertStatus status);
    List<Alert> findBySeverity(AlertSeverity severity);
}
