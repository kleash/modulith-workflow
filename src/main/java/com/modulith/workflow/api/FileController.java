package com.modulith.workflow.api;

import com.modulith.workflow.workflows.domain.FileDirection;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/files")
@RequiredArgsConstructor
public class FileController {

    private final FileReceiptRepository repository;

    @GetMapping("/inbox")
    public ResponseEntity<List<FileReceipt>> inbox(@RequestParam(value = "workflow", required = false) String workflow,
                                                   @RequestParam(value = "status", required = false) FileStatus status) {
        return ResponseEntity.ok(filterByDirection(FileDirection.INBOUND, workflow, status));
    }

    @GetMapping("/outbox")
    public ResponseEntity<List<FileReceipt>> outbox(@RequestParam(value = "workflow", required = false) String workflow,
                                                    @RequestParam(value = "status", required = false) FileStatus status) {
        return ResponseEntity.ok(filterByDirection(FileDirection.OUTBOUND, workflow, status));
    }

    private List<FileReceipt> filterByDirection(FileDirection direction, String workflow, FileStatus status) {
        return repository.findAll().stream()
                .filter(f -> direction.equals(f.getDirection()))
                .filter(f -> workflow == null || f.getWorkflow().equalsIgnoreCase(workflow))
                .filter(f -> status == null || status.equals(f.getStatus()))
                .collect(Collectors.toList());
    }
}
