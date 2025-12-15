package com.modulith.workflow.api;

import com.modulith.workflow.alerts.domain.Alert;
import com.modulith.workflow.alerts.domain.AlertSeverity;
import com.modulith.workflow.alerts.service.AlertService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/alerts")
@RequiredArgsConstructor
public class AlertController {

    private final AlertService alertService;

    @GetMapping
    public ResponseEntity<List<Alert>> list(@RequestParam(value = "severity", required = false) AlertSeverity severity) {
        if (severity != null) {
            return ResponseEntity.ok(alertService.findBySeverity(severity));
        }
        return ResponseEntity.ok(alertService.findAll());
    }

    @PostMapping("/{id}/resolve")
    public ResponseEntity<Alert> resolve(@PathVariable Long id) {
        return ResponseEntity.ok(alertService.resolve(id));
    }
}
