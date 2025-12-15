package com.modulith.workflow.platform.audit;

import lombok.*;

import javax.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "audit_event")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String actor;
    private String action;
    private String targetType;
    private String targetId;

    @Lob
    private String metadata;

    private Instant createdAt;
}
