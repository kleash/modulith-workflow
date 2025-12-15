package com.modulith.workflow.api;

import com.modulith.workflow.alerts.domain.Alert;
import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class AlertControllerTest {

    @Test
    void listsAndResolvesAlerts() {
        AlertService alertService = mock(AlertService.class);
        Alert alert = Alert.builder().id(1L).severity(AlertSeverity.CRITICAL).createdAt(Instant.now()).build();
        when(alertService.findAll()).thenReturn(List.of(alert));
        when(alertService.findBySeverity(AlertSeverity.CRITICAL)).thenReturn(List.of(alert));
        when(alertService.resolve(1L)).thenReturn(alert);

        AlertController controller = new AlertController(alertService);

        assertThat(controller.list(null).getBody()).containsExactly(alert);
        assertThat(controller.list(AlertSeverity.CRITICAL).getBody()).containsExactly(alert);
        assertThat(controller.resolve(1L).getBody()).isEqualTo(alert);
    }
}
