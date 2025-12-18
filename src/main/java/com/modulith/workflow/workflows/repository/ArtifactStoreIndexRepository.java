package com.modulith.workflow.workflows.repository;

import com.modulith.workflow.workflows.domain.ArtifactStoreIndex;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ArtifactStoreIndexRepository extends JpaRepository<ArtifactStoreIndex, Long> {

    Optional<ArtifactStoreIndex> findByFileReceiptIdAndStageAndAttempt(Long fileId, String stage, Integer attempt);

    List<ArtifactStoreIndex> findByFileReceiptIdOrderByCreatedAtDesc(Long fileId);

    Optional<ArtifactStoreIndex> findTopByFileReceiptIdAndStageOrderByAttemptDesc(Long fileId, String stage);
}
