package com.modulith.workflow.workflows.domain;

import lombok.*;

import javax.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "retry_job", indexes = {
        @Index(name = "idx_retry_status_scheduled", columnList = "status,scheduled_for")
}, uniqueConstraints = {
        @UniqueConstraint(name = "uk_retry_job_idempotency", columnNames = {"idempotency_key"})
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetryJob {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "file_id")
    private FileReceipt fileReceipt;

    private String fromStage;
    private String toStage;

    @Enumerated(EnumType.STRING)
    private RetryJobStatus status;

    @Column(name = "scheduled_for")
    private Instant scheduledFor;
    @Lob
    private String optionsJson;
    private Instant createdAt;
    private String createdBy;
    private String lastError;
    @Column(name = "idempotency_key")
    private String idempotencyKey;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (status == null) {
            status = RetryJobStatus.PENDING;
        }
    }
}
