package com.modulith.workflow.platform.audit;

import lombok.*;

import javax.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "manual_action_audit", indexes = {
        @Index(name = "idx_manual_action_file_action", columnList = "file_id,action")
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ManualActionAudit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String actor;
    private String action;
    @Column(name = "file_id")
    private Long fileId;
    @Column(name = "trade_id")
    private Long tradeId;
    private String reason;
    private String beforeRef;
    private String afterRef;
    private Instant createdAt;
    private String approvalActor;
    private String approvalNote;
    private String correlationId;
    @Builder.Default
    private boolean success = true;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
