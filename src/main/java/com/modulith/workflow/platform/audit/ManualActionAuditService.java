package com.modulith.workflow.platform.audit;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
@RequiredArgsConstructor
public class ManualActionAuditService {

    private static final Logger log = LoggerFactory.getLogger(ManualActionAuditService.class);
    private final ManualActionAuditRepository repository;

    @Transactional
    public ManualActionAudit record(String action,
                                    Long fileId,
                                    Long tradeId,
                                    String reason,
                                    String actor,
                                    String correlationId,
                                    boolean success,
                                    String beforeRef,
                                    String afterRef,
                                    String approvalActor,
                                    String approvalNote) {
        ManualActionAudit audit = ManualActionAudit.builder()
                .action(action)
                .fileId(fileId)
                .tradeId(tradeId)
                .reason(reason)
                .actor(actor)
                .correlationId(correlationId)
                .success(success)
                .beforeRef(beforeRef)
                .afterRef(afterRef)
                .approvalActor(approvalActor)
                .approvalNote(approvalNote)
                .build();
        ManualActionAudit saved = repository.save(audit);
        log.info("Manual action audit recorded action={} fileId={} tradeId={} success={}",
                action, fileId, tradeId, success);
        return saved;
    }

    @Transactional(readOnly = true)
    public Optional<ManualActionAudit> latestForFile(Long fileId) {
        return repository.findByFileIdOrderByCreatedAtDesc(fileId).stream().findFirst();
    }
}
