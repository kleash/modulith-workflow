package com.modulith.workflow.workflows.domain;

import lombok.*;

import javax.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "repair_patch", indexes = {
        @Index(name = "idx_repair_scope_target", columnList = "scope,target_id")
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RepairPatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String scope;
    @Column(name = "target_id")
    private String targetId;
    private String patchType;
    @Lob
    private String patchBody;
    private String appliedBy;
    private Instant appliedAt;
    private String approvedBy;
    private boolean dryRun;
    private String beforeRef;
    private String afterRef;

    @PrePersist
    public void prePersist() {
        if (appliedAt == null) {
            appliedAt = Instant.now();
        }
    }
}
