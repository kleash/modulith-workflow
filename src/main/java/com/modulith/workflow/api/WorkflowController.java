package com.modulith.workflow.api;

import com.modulith.workflow.workflows.domain.WorkflowInstance;
import com.modulith.workflow.workflows.domain.WorkflowStatusSummary;
import com.modulith.workflow.workflows.service.WorkflowMonitorService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/workflows")
@RequiredArgsConstructor
public class WorkflowController {

    private final WorkflowMonitorService monitorService;

    @GetMapping
    public ResponseEntity<List<WorkflowInstance>> all() {
        return ResponseEntity.ok(monitorService.listInstances());
    }

    @GetMapping("/status")
    public ResponseEntity<List<WorkflowStatusSummary>> status() {
        return ResponseEntity.ok(monitorService.summarize());
    }

    @GetMapping("/{id}")
    public ResponseEntity<WorkflowInstance> byId(@PathVariable Long id) {
        return ResponseEntity.ok(monitorService.findInstance(id));
    }
}
