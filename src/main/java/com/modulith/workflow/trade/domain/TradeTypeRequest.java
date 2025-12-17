package com.modulith.workflow.trade.domain;

import lombok.*;

import javax.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "trade_type_request", uniqueConstraints = {
        @UniqueConstraint(name = "uk_type_request_code", columnNames = {"type_code"})
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TradeTypeRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "type_code")
    private String typeCode;

    private String requestId;

    @Enumerated(EnumType.STRING)
    private TradeTypeRequestStatus status;

    private Instant createdAt;
    private Instant lastResponseAt;
    private String message;

    @Version
    private Long version;
}
