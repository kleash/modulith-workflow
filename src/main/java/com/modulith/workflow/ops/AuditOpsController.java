package com.modulith.workflow.ops;

import com.modulith.workflow.platform.audit.ManualActionAudit;
import com.modulith.workflow.platform.audit.ManualActionAuditRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/ops/audit")
@RequiredArgsConstructor
public class AuditOpsController {

    private final ManualActionAuditRepository repository;

    @GetMapping
    @PreAuthorize("hasRole('OPS_ADMIN')")
    public List<ManualActionAudit> search(@RequestParam(value = "fileId", required = false) Long fileId,
                                          @RequestParam(value = "action", required = false) String action,
                                          @RequestParam(value = "correlationId", required = false) String correlationId,
                                          @RequestParam(value = "limit", defaultValue = "100") int limit) {
        List<ManualActionAudit> audits = repository.search(fileId, action, correlationId);
        if (audits.size() <= limit) {
            return audits;
        }
        return audits.subList(0, limit);
    }
}
