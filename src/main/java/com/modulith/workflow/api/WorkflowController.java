package com.modulith.workflow.api;

import com.modulith.workflow.workflows.domain.FileReceipt;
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
    public ResponseEntity<List<FileReceipt>> all() {
        return ResponseEntity.ok(monitorService.listFiles());
    }

    @GetMapping("/status")
    public ResponseEntity<List<WorkflowStatusSummary>> status() {
        return ResponseEntity.ok(monitorService.summarize());
    }

    @GetMapping("/{id}")
    public ResponseEntity<FileReceipt> byId(@PathVariable Long id) {
        return ResponseEntity.ok(monitorService.findFile(id));
    }
}
