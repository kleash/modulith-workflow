package com.modulith.workflow.workflows.repository;

import com.modulith.workflow.workflows.domain.RetryJob;
import com.modulith.workflow.workflows.domain.RetryJobStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import javax.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface RetryJobRepository extends JpaRepository<RetryJob, Long> {

    List<RetryJob> findByStatusAndScheduledForBeforeOrderByScheduledForAsc(RetryJobStatus status, Instant scheduledFor);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<RetryJob> findByIdempotencyKey(String idempotencyKey);
}
