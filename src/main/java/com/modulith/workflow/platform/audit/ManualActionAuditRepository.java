package com.modulith.workflow.platform.audit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ManualActionAuditRepository extends JpaRepository<ManualActionAudit, Long> {

    List<ManualActionAudit> findByFileIdOrderByCreatedAtDesc(Long fileId);

    @Query("select a from ManualActionAudit a " +
            "where (:fileId is null or a.fileId = :fileId) " +
            "and (:action is null or a.action = :action) " +
            "and (:correlationId is null or a.correlationId = :correlationId) " +
            "order by a.createdAt desc")
    List<ManualActionAudit> search(@Param("fileId") Long fileId,
                                   @Param("action") String action,
                                   @Param("correlationId") String correlationId);
}
