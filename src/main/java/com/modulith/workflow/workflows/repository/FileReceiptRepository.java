package com.modulith.workflow.workflows.repository;

import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface FileReceiptRepository extends JpaRepository<FileReceipt, Long> {
    Optional<FileReceipt> findByChecksum(String checksum);
    List<FileReceipt> findBySourceSystemAndReceivedAtAfter(String sourceSystem, Instant after);
    List<FileReceipt> findByStatus(FileStatus status);
}
