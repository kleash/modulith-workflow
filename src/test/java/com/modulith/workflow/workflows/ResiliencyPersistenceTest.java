package com.modulith.workflow.workflows;

import com.modulith.workflow.platform.audit.ManualActionAudit;
import com.modulith.workflow.platform.audit.ManualActionAuditRepository;
import com.modulith.workflow.workflows.domain.*;
import com.modulith.workflow.workflows.repository.*;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@DataJpaTest
class ResiliencyPersistenceTest {

    @Autowired
    private FileReceiptRepository fileReceiptRepository;
    @Autowired
    private ArtifactStoreIndexRepository artifactStoreIndexRepository;
    @Autowired
    private ManualActionAuditRepository manualActionAuditRepository;
    @Autowired
    private RetryJobRepository retryJobRepository;
    @Autowired
    private AckOverrideRepository ackOverrideRepository;
    @Autowired
    private RepairPatchRepository repairPatchRepository;

    @Test
    void fileReceiptTracksStageAttemptAndVersion() {
        FileReceipt receipt = fileReceiptRepository.save(newReceipt());
        long versionBefore = receipt.getVersion();

        receipt.setStatus(FileStatus.STORED);
        receipt.setError("fail");
        receipt.setLastError("fail");
        FileReceipt updated = fileReceiptRepository.saveAndFlush(receipt);

        Assertions.assertThat(updated.getStage()).isEqualTo(FileStatus.STORED.name());
        Assertions.assertThat(updated.getAttempt()).isEqualTo(1);
        Assertions.assertThat(updated.getVersion()).isGreaterThan(versionBefore);
        Assertions.assertThat(updated.getUpdatedAt()).isNotNull();
        Assertions.assertThat(updated.getLastError()).isEqualTo("fail");
    }

    @Test
    void artifactIndexUniquePerStageAttempt() {
        FileReceipt receipt = fileReceiptRepository.save(newReceipt());
        artifactStoreIndexRepository.saveAndFlush(ArtifactStoreIndex.builder()
                .fileReceipt(receipt)
                .stage("ARCHIVE")
                .attempt(1)
                .location("s3://archive/key")
                .checksum("abc")
                .sizeBytes(12L)
                .build());

        ArtifactStoreIndex duplicateAttempt = ArtifactStoreIndex.builder()
                .fileReceipt(receipt)
                .stage("ARCHIVE")
                .attempt(1)
                .location("s3://archive/other")
                .checksum("def")
                .sizeBytes(5L)
                .build();

        Assertions.assertThatThrownBy(() -> artifactStoreIndexRepository.saveAndFlush(duplicateAttempt))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void manualActionAuditOrdersNewestFirst() {
        FileReceipt receipt = fileReceiptRepository.save(newReceipt());
        ManualActionAudit older = ManualActionAudit.builder()
                .fileId(receipt.getId())
                .actor("ops")
                .action("RETRY")
                .reason("first")
                .createdAt(Instant.now().minusSeconds(20))
                .build();
        ManualActionAudit newer = ManualActionAudit.builder()
                .fileId(receipt.getId())
                .actor("ops")
                .action("RETRY")
                .reason("second")
                .createdAt(Instant.now())
                .build();
        manualActionAuditRepository.saveAll(List.of(older, newer));

        List<ManualActionAudit> audits = manualActionAuditRepository.findByFileIdOrderByCreatedAtDesc(receipt.getId());
        Assertions.assertThat(audits).hasSize(2);
        Assertions.assertThat(audits.get(0).getReason()).isEqualTo("second");
        Assertions.assertThat(audits.get(0).isSuccess()).isTrue();
    }

    @Test
    void retryJobDefaultStatusAndLookupOrdering() {
        FileReceipt receipt = fileReceiptRepository.save(newReceipt());
        RetryJob retryJob = retryJobRepository.saveAndFlush(RetryJob.builder()
                .fileReceipt(receipt)
                .fromStage("PARSE")
                .toStage("SEND")
                .scheduledFor(Instant.now().plusSeconds(60))
                .optionsJson("{\"force\":false}")
                .createdBy("opsUser")
                .idempotencyKey("retry-" + receipt.getId())
                .build());

        Assertions.assertThat(retryJob.getStatus()).isEqualTo(RetryJobStatus.PENDING);
        List<RetryJob> due = retryJobRepository.findByStatusAndScheduledForBeforeOrderByScheduledForAsc(
                RetryJobStatus.PENDING,
                Instant.now().plusSeconds(120));
        Assertions.assertThat(due).extracting(RetryJob::getId).contains(retryJob.getId());
    }

    @Test
    void retryJobIdempotencyIsUnique() {
        FileReceipt receipt = fileReceiptRepository.save(newReceipt());
        retryJobRepository.saveAndFlush(RetryJob.builder()
                .fileReceipt(receipt)
                .fromStage("DLQ")
                .toStage("REPLAY")
                .idempotencyKey("dlq-key")
                .createdBy("ops")
                .build());

        RetryJob duplicate = RetryJob.builder()
                .fileReceipt(receipt)
                .fromStage("DLQ")
                .toStage("REPLAY")
                .idempotencyKey("dlq-key")
                .createdBy("ops")
                .build();

        Assertions.assertThatThrownBy(() -> retryJobRepository.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void ackOverrideUniquePerCorrelationAndTarget() {
        FileReceipt receipt = fileReceiptRepository.save(newReceipt());
        ackOverrideRepository.saveAndFlush(AckOverride.builder()
                .correlationId("corr-1")
                .target("MUREX")
                .payloadJson("{}")
                .fileReceipt(receipt)
                .tradeIds("T1")
                .build());

        AckOverride duplicate = AckOverride.builder()
                .correlationId("corr-1")
                .target("MUREX")
                .payloadJson("{}")
                .fileReceipt(receipt)
                .tradeIds("T2")
                .build();

        Assertions.assertThatThrownBy(() -> ackOverrideRepository.saveAndFlush(duplicate))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void repairPatchStoredWithHistoryPointers() {
        repairPatchRepository.saveAndFlush(RepairPatch.builder()
                .scope("TRADE")
                .targetId("T-1")
                .patchType("REPLACE")
                .patchBody("{\"status\":\"READY\"}")
                .appliedBy("ops")
                .approvedBy("admin")
                .dryRun(false)
                .beforeRef("s3://before")
                .afterRef("s3://after")
                .build());

        List<RepairPatch> patches = repairPatchRepository.findByScopeAndTargetIdOrderByAppliedAtDesc("TRADE", "T-1");
        Assertions.assertThat(patches).hasSize(1);
        Assertions.assertThat(patches.get(0).getAppliedBy()).isEqualTo("ops");
        Assertions.assertThat(patches.get(0).getPatchBody()).contains("READY");
    }

    private FileReceipt newReceipt() {
        return FileReceipt.builder()
                .sourceSystem("TEST")
                .workflow("workflow1")
                .fileName("file-" + UUID.randomUUID())
                .checksum(UUID.randomUUID().toString())
                .status(FileStatus.RECEIVED)
                .direction(FileDirection.INBOUND)
                .receivedAt(Instant.now())
                .build();
    }
}
