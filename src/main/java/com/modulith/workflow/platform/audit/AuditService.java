package com.modulith.workflow.platform.audit;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
public class AuditService {

    private final AuditEventRepository repository;

    @Transactional
    public AuditEvent record(String actor, String action, String targetType, String targetId, String metadata) {
        AuditEvent event = AuditEvent.builder()
                .actor(actor)
                .action(action)
                .targetType(targetType)
                .targetId(targetId)
                .metadata(metadata)
                .createdAt(Instant.now())
                .build();
        return repository.save(event);
    }
}
