package com.modulith.workflow.trade.domain;

public enum TradeStatus {
    TYPE_PENDING,
    TYPE_REQUESTED,
    TYPE_READY,
    SENT_MUREX,
    MUREX_ACKED,
    MUREX_FAILED,
    EXPORTED,
    // Legacy statuses kept for compatibility with existing data; new flow should not set these.
    PENDING_ENRICHMENT,
    SENT,
    ACKED,
    FAILED
}
