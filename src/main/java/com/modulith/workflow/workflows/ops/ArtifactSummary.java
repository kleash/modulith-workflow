package com.modulith.workflow.workflows.ops;

import java.time.Instant;

public record ArtifactSummary(Long id,
                              String stage,
                              Integer attempt,
                              String contentType,
                              Long sizeBytes,
                              String checksum,
                              String location,
                              Instant createdAt) {
}
