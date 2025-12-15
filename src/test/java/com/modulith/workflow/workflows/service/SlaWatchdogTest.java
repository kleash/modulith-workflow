package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.repository.AlertRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class SlaWatchdogTest {

    @Autowired
    private SlaWatchdog watchdog;
    @Autowired
    private AlertRepository alertRepository;

    @Test
    void createsAlertWhenNoSdwFileBySla() {
        alertRepository.deleteAll();
        watchdog.checkWorkflow1Sla();
        assertThat(alertRepository.findAll()).isNotEmpty();
    }
}
