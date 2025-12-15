package com.modulith.workflow.platform.audit;

import lombok.RequiredArgsConstructor;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.AfterReturning;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Aspect
@Component
@RequiredArgsConstructor
public class AuditAspect {

    private static final Logger log = LoggerFactory.getLogger(AuditAspect.class);
    private final AuditService auditService;

    @AfterReturning(value = "@annotation(audited)", returning = "result")
    public void afterAudited(JoinPoint joinPoint, Audited audited, Object result) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String actor = authentication != null ? authentication.getName() : "system";
        String targetId = result != null ? result.toString() : "";
        auditService.record(actor, audited.action(), audited.targetType(), targetId, null);
        log.debug("Audit event action={} actor={} targetType={} targetId={}",
                audited.action(), actor, audited.targetType(), targetId);
    }
}
