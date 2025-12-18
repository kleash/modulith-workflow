package com.modulith.workflow.trade.domain;

import lombok.*;

import javax.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "trade_type", uniqueConstraints = {
        @UniqueConstraint(name = "uk_trade_type_code", columnNames = {"code"})
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TradeType {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String code;
    private String description;
    private String source;
    private Instant receivedAt;

    @Version
    private Long version;
}
