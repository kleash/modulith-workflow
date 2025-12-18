package com.modulith.workflow.workflows.ops;

import java.util.List;
import java.util.Map;

public record OpsActionResponse(Long fileId,
                                Integer attempt,
                                boolean dryRun,
                                String action,
                                String message,
                                List<String> steps,
                                Map<String, Object> details) {
}
