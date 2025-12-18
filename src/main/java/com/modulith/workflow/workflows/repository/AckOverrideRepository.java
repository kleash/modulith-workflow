package com.modulith.workflow.workflows.repository;

import com.modulith.workflow.workflows.domain.AckOverride;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AckOverrideRepository extends JpaRepository<AckOverride, Long> {

    Optional<AckOverride> findByCorrelationIdAndTarget(String correlationId, String target);
}
