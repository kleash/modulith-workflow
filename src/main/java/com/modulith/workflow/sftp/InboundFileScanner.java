package com.modulith.workflow.sftp;

import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.service.WorkflowIngestionService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

@Component
@RequiredArgsConstructor
public class InboundFileScanner {

    private static final Logger log = LoggerFactory.getLogger(InboundFileScanner.class);
    private final WorkflowProperties workflowProperties;
    private final WorkflowIngestionService ingestionService;

    @Scheduled(fixedDelayString = "PT30S")
    public void scanPushFolders() {
        scan(workflowProperties.getWorkflow1(), 1);
        scan(workflowProperties.getWorkflow2(), 2);
        scan(workflowProperties.getWorkflow3(), 3);
    }

    private void scan(WorkflowProperties.WorkflowConfig config, int workflowNumber) {
        if (!"push".equalsIgnoreCase(config.getMode())) {
            return;
        }
        try {
            Path inbound = Path.of(config.getInboundPath());
            Files.createDirectories(inbound);
            Files.list(inbound)
                    .filter(Files::isRegularFile)
                    .filter(path -> !path.toString().endsWith(".part") && !path.toString().endsWith(".done"))
                    .forEach(path -> {
                        log.info("Detected inbound file {} for workflow {}", path, workflowNumber);
                        switch (workflowNumber) {
                            case 1:
                                ingestionService.ingestWorkflow1(path);
                                break;
                            case 2:
                                ingestionService.ingestWorkflow2(path);
                                break;
                            case 3:
                                ingestionService.ingestWorkflow3(path);
                                break;
                            default:
                                break;
                        }
                        Path done = Path.of(path.toString() + ".done");
                        try {
                            Files.move(path, done);
                        } catch (Exception e) {
                            log.warn("Unable to mark {} as done", path, e);
                        }
                    });
        } catch (Exception e) {
            log.error("Failed to scan inbound folder for workflow {}", workflowNumber, e);
        }
    }
}
