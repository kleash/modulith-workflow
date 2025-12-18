package com.modulith.workflow.workflows.repository;

import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import javax.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface FileReceiptRepository extends JpaRepository<FileReceipt, Long> {
    Optional<FileReceipt> findByChecksum(String checksum);
    List<FileReceipt> findBySourceSystemAndReceivedAtAfter(String sourceSystem, Instant after);
    List<FileReceipt> findByStatus(FileStatus status);
    Optional<FileReceipt> findByCorrelationId(String correlationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select fr from FileReceipt fr where fr.id = :id")
    Optional<FileReceipt> findByIdForUpdate(@Param("id") Long id);

    List<FileReceipt> findByWorkflowAndStatusInAndUpdatedAtBeforeOrderByUpdatedAtAsc(
            String workflow,
            List<FileStatus> statuses,
            Instant updatedAt);
}
