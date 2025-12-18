package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.service.Workflow1Service;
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
public class Workflow1Orchestrator {

    private static final Logger log = LoggerFactory.getLogger(Workflow1Orchestrator.class);
    private final Workflow1StagePoll stagePoll;
    private final WorkflowIngestionService ingestionService;
    private final FileStorageStage fileStorageStage;
    private final Workflow1Service workflow1Service;
    private final Workflow1SendStage workflow1SendStage;
    private final WorkflowProperties properties;

    @Scheduled(cron = "${workflow.workflow1.pull-cron:0 0/5 * * * *}")
    public void runScheduled() {
        runOnce();
    }

    public void runOnce() {
        Optional<Path> fileOpt = stagePoll.poll();
        if (fileOpt.isEmpty()) {
            return;
        }
        processFile(fileOpt.get());
    }

    private void processFile(Path file) {
        try {
            FileReceipt receipt = ingestionService.ingestWorkflow1(file);

            if (!FileStatus.STORED.equals(receipt.getStatus())) {
                fileStorageStage.store(receipt, file, "workflow1/archive");
            }

            Path transformedPath = file;
            if (!FileStatus.SENT.equals(receipt.getStatus())) {
                transformedPath = workflow1Service.transform(receipt, file);
            }

            if (!FileStatus.SENT.equals(receipt.getStatus())) {
                workflow1SendStage.send(receipt, transformedPath, properties.getWorkflow1().getRemote());
            }
        } catch (Exception e) {
            log.error("Workflow1 orchestration failed for file {}", file, e);
        }
    }
}
