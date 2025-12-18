package com.modulith.workflow.workflows.domain;

public enum ArtifactStage {
    RAW,
    ARCHIVE,
    TRANSFORMED,
    PARSED,
    EXPORT,
    KAFKA_PAYLOAD,
    ACK,
    TYPE_REQUESTS
}
