package com.modulith.workflow.workflows.domain;

import lombok.*;

import javax.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "file_receipt", uniqueConstraints = {
        @UniqueConstraint(name = "uk_file_checksum", columnNames = {"checksum"})
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FileReceipt {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String sourceSystem;
    private String workflow;
    private String fileName;
    private String checksum;
    @Column(name = "s3_key")
    private String s3Key;

    @Enumerated(EnumType.STRING)
    private FileStatus status;

    private Instant receivedAt;
    @Column(name = "transformed_key")
    private String transformedKey;

    @Enumerated(EnumType.STRING)
    private FileDirection direction;

    private String correlationId;
    private String error;
    @Builder.Default
    private Integer recordsProcessed = 0;
    @Builder.Default
    private Integer recordsFailed = 0;
    @Builder.Default
    private Integer recordsSent = 0;
    @Builder.Default
    private Integer recordsAcked = 0;
    @Builder.Default
    private Integer recordsExported = 0;
    private Instant exportedAt;
    private String exportFileName;
    private String exportCorrelationId;
    private String exportError;

    private String stage;
    @Builder.Default
    private Integer attempt = 1;
    @Builder.Default
    private boolean paused = false;
    @Builder.Default
    private boolean ignored = false;
    @Builder.Default
    private boolean forceComplete = false;
    @Column(name = "last_error")
    private String lastError;
    private Instant updatedAt;

    @Version
    private Long version;

    @PrePersist
    public void prePersist() {
        if (stage == null && status != null) {
            stage = status.name();
        }
        updatedAt = Instant.now();
    }

    @PreUpdate
    public void preUpdate() {
        if (status != null) {
            stage = status.name();
        }
        updatedAt = Instant.now();
    }
}
