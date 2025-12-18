package com.modulith.workflow.platform.error;

import java.time.Instant;
import java.util.List;

public record ErrorResponse(Instant timestamp,
                            String traceId,
                            String errorCode,
                            String message,
                            List<String> details) {
}
