package com.modulith.workflow.workflows.domain;

import lombok.*;

import javax.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "artifact_store_index", uniqueConstraints = {
        @UniqueConstraint(name = "uk_artifact_attempt", columnNames = {"file_id", "stage", "attempt"})
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ArtifactStoreIndex {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "file_id")
    private FileReceipt fileReceipt;

    private String stage;
    @Builder.Default
    private Integer attempt = 1;
    private String location;
    private String checksum;
    private String contentType;
    private Long sizeBytes;
    private Instant createdAt;
    private Instant retentionAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
