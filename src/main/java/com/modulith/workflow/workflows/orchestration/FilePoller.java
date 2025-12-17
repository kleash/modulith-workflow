package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.sftp.SftpService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class FilePoller {

    private static final Logger log = LoggerFactory.getLogger(FilePoller.class);
    private final SftpService sftpService;

    public Optional<Path> poll(WorkflowProperties.WorkflowConfig config) {
        if ("pull".equalsIgnoreCase(config.getMode())) {
            return pollRemote(config);
        }
        return pollLocal(config.getInboundPath());
    }

    private Optional<Path> pollRemote(WorkflowProperties.WorkflowConfig config) {
        List<String> files = sftpService.listRemoteFiles(config.getRemote());
        if (files.isEmpty()) {
            return Optional.empty();
        }
        String fileName = files.get(0);
        Path local = sftpService.pullFile(config.getRemote(), fileName, config.getInboundPath());
        log.info("Pulled remote file {} for workflow inbound {}", fileName, config.getInboundPath());
        return Optional.of(local);
    }

    private Optional<Path> pollLocal(String inboundPath) {
        try {
            Path inbound = Path.of(inboundPath);
            Files.createDirectories(inbound);
            return Files.list(inbound)
                    .filter(Files::isRegularFile)
                    .filter(path -> !path.toString().endsWith(".part") && !path.toString().endsWith(".done"))
                    .sorted(Comparator.comparing(Path::getFileName))
                    .findFirst();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to poll inbound folder " + inboundPath, e);
        }
    }
}
