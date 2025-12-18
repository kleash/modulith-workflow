package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.service.Workflow3Service;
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
public class Workflow3Orchestrator {

    private static final Logger log = LoggerFactory.getLogger(Workflow3Orchestrator.class);
    private final WorkflowProperties properties;
    private final FilePoller filePoller;
    private final FileStorageStage fileStorageStage;
    private final WorkflowIngestionService ingestionService;
    private final Workflow3Service workflow3Service;
    private final Workflow3SendStage workflow3SendStage;

    @Scheduled(cron = "${workflow.workflow3.pull-cron:0 0/2 * * * *}")
    public void runScheduled() {
        runOnce();
    }

    public void runOnce() {
        Optional<Path> fileOpt = filePoller.poll(properties.getWorkflow3());
        fileOpt.ifPresent(this::processFile);
    }

    private void processFile(Path file) {
        try {
            FileReceipt receipt = ingestionService.ingestWorkflow3(file);
            if (!FileStatus.STORED.equals(receipt.getStatus())) {
                fileStorageStage.store(receipt, file, "workflow3/archive");
            }
            if (receipt.isPaused() || receipt.isIgnored() || receipt.isForceComplete()) {
                log.info("Skipping workflow3 file {} due to state flags paused={}, ignored={}, forceComplete={}",
                        receipt.getId(), receipt.isPaused(), receipt.isIgnored(), receipt.isForceComplete());
                return;
            }
            if (FileStatus.EXPORTED.equals(receipt.getStatus())) {
                return;
            }
            if (!FileStatus.TRADES_READY.equals(receipt.getStatus())
                    && !FileStatus.AWAITING_ACKS.equals(receipt.getStatus())
                    && !FileStatus.PARTIAL_EXPORTED.equals(receipt.getStatus())) {
                workflow3Service.parseAndPrepare(receipt.getId(), file.toString());
            }
            workflow3SendStage.sendTrades(receipt.getId());
        } catch (Exception e) {
            log.error("Workflow3 orchestration failed for file {}", file, e);
        }
    }
}
