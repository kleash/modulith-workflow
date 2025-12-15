package com.modulith.workflow.sftp;

import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.service.WorkflowIngestionService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;

@Component
@RequiredArgsConstructor
public class SftpPullScheduler {

    private static final Logger log = LoggerFactory.getLogger(SftpPullScheduler.class);
    private final WorkflowProperties workflowProperties;
    private final SftpService sftpService;
    private final WorkflowIngestionService ingestionService;

    @Scheduled(cron = "${workflow.workflow1.pull-cron:0 0/5 * * * *}")
    public void pullWorkflow1() {
        if (!"pull".equalsIgnoreCase(workflowProperties.getWorkflow1().getMode())) {
            return;
        }
        pull(workflowProperties.getWorkflow1(), 1);
    }

    @Scheduled(cron = "${workflow.workflow2.pull-cron:0 0/10 * * * *}")
    public void pullWorkflow2() {
        if (!"pull".equalsIgnoreCase(workflowProperties.getWorkflow2().getMode())) {
            return;
        }
        pull(workflowProperties.getWorkflow2(), 2);
    }

    @Scheduled(cron = "${workflow.workflow3.pull-cron:0 0/2 * * * *}")
    public void pullWorkflow3() {
        if (!"pull".equalsIgnoreCase(workflowProperties.getWorkflow3().getMode())) {
            return;
        }
        pull(workflowProperties.getWorkflow3(), 3);
    }

    private void pull(WorkflowProperties.WorkflowConfig config, int workflowNumber) {
        try {
            List<String> files = sftpService.listRemoteFiles(config.getRemote());
            for (String file : files) {
                Path local = sftpService.pullFile(config.getRemote(), file, config.getInboundPath());
                switch (workflowNumber) {
                    case 1:
                        ingestionService.ingestWorkflow1(local);
                        break;
                    case 2:
                        ingestionService.ingestWorkflow2(local);
                        break;
                    case 3:
                        ingestionService.ingestWorkflow3(local);
                        break;
                    default:
                        break;
                }
            }
        } catch (Exception e) {
            log.error("Failed pulling files for workflow {}", workflowNumber, e);
        }
    }
}
