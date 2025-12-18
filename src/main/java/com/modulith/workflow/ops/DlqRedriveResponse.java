package com.modulith.workflow.ops;

public record DlqRedriveResponse(String topic,
                                 int partition,
                                 long offset,
                                 boolean dryRun,
                                 String action,
                                 String message,
                                 String idempotencyKey) {
}
