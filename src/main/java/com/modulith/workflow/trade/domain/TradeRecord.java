package com.modulith.workflow.trade.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.modulith.workflow.workflows.domain.FileReceipt;
import lombok.*;

import javax.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "trade_record", indexes = {
        @Index(name = "idx_trade_id", columnList = "tradeId"),
        @Index(name = "idx_trade_type_code", columnList = "typeCode")
}, uniqueConstraints = {
        @UniqueConstraint(name = "uk_trade_id", columnNames = {"tradeId"})
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TradeRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String tradeId;
    private String typeCode;

    @Enumerated(EnumType.STRING)
    private TradeStatus status;

    @Lob
    private String payload;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "file_id")
    private FileReceipt fileReceipt;

    private Instant sentAt;
    private Instant ackedAt;
    private String mxCorrelationId;
    private String statusMessage;
    private String typeRequestId;
    private Instant exportedAt;
    private String exportBatchId;
    private String lastError;

    @Version
    private Long version;

    @JsonProperty("fileId")
    public Long getFileId() {
        return fileReceipt != null ? fileReceipt.getId() : null;
    }
}
