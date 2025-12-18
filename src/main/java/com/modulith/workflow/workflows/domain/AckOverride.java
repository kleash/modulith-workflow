package com.modulith.workflow.workflows.domain;

import lombok.*;

import javax.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "ack_override", uniqueConstraints = {
        @UniqueConstraint(name = "uk_ack_override", columnNames = {"correlation_id", "target"})
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AckOverride {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "correlation_id")
    private String correlationId;
    @Column(name = "target")
    private String target;
    @Lob
    private String payloadJson;
    private Instant appliedAt;
    private String appliedBy;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "file_id")
    private FileReceipt fileReceipt;
    @Lob
    private String tradeIds;
    private String status;

    @PrePersist
    public void prePersist() {
        if (appliedAt == null) {
            appliedAt = Instant.now();
        }
    }
}
