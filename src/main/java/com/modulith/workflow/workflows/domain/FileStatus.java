package com.modulith.workflow.workflows.domain;

public enum FileStatus {
    RECEIVED,
    STORED,
    PARSED,
    TRANSFORMED,
    SENT,
    ACK_PENDING,
    ACKED,
    FAILED,
    SLA_BREACHED,
    TRADES_READY,
    AWAITING_ACKS,
    EXPORT_PENDING,
    EXPORTED,
    PARTIAL_EXPORTED
}
