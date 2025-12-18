package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.service.Workflow2Service;
import com.modulith.workflow.workflows.service.WorkflowIngestionService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class Workflow2Orchestrator {

    private static final Logger log = LoggerFactory.getLogger(Workflow2Orchestrator.class);
    private final WorkflowProperties properties;
    private final FilePoller filePoller;
    private final FileStorageStage fileStorageStage;
    private final WorkflowIngestionService ingestionService;
    private final Workflow2Service workflow2Service;

    @Scheduled(cron = "${workflow.workflow2.pull-cron:0 0/10 * * * *}")
    public void runScheduled() {
        runOnce();
    }

    public void runOnce() {
        Optional<Path> fileOpt = filePoller.poll(properties.getWorkflow2());
        fileOpt.ifPresent(this::processFile);
    }

    private void processFile(Path file) {
        try {
            FileReceipt receipt = ingestionService.ingestWorkflow2(file);
            if (!FileStatus.STORED.equals(receipt.getStatus())) {
                fileStorageStage.store(receipt, file, "workflow2/archive");
            }
            if (!FileStatus.PARSED.equals(receipt.getStatus())) {
                workflow2Service.parseAndUpsert(receipt.getId(), file.toString());
            }
        } catch (Exception e) {
            log.error("Workflow2 orchestration failed for file {}", file, e);
        }
    }
}
