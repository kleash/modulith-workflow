package com.modulith.workflow.sftp;

import com.jcraft.jsch.ChannelSftp;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Vector;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SftpService {

    private static final Logger log = LoggerFactory.getLogger(SftpService.class);
    private final WorkflowProperties properties;

    public List<String> listRemoteFiles(WorkflowProperties.Remote remote) {
        try (SftpClient client = new SftpClient(remote.getHost(), remote.getPort(), remote.getUser(), remote.getPassword())) {
            Vector<ChannelSftp.LsEntry> entries = client.list(remote.getPath());
            return entries.stream()
                    .filter(e -> !e.getFilename().equals(".") && !e.getFilename().equals(".."))
                    .map(ChannelSftp.LsEntry::getFilename)
                    .collect(Collectors.toList());
        } catch (Exception e) {
            log.error("Failed to list remote files for {}", remote.getHost(), e);
            throw new IllegalStateException("Unable to list remote files", e);
        }
    }

    public Path pullFile(WorkflowProperties.Remote remote, String fileName, String inboundPath) {
        try {
            Files.createDirectories(Path.of(inboundPath));
            Path local = Path.of(inboundPath, fileName);
            try (SftpClient client = new SftpClient(remote.getHost(), remote.getPort(), remote.getUser(), remote.getPassword())) {
                client.downloadTo(local, remote.getPath() + "/" + fileName);
            }
            return local;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to pull file " + fileName, e);
        }
    }

    public void pushFile(Path localPath, WorkflowProperties.Remote remote, String remoteFileName) {
        try (SftpClient client = new SftpClient(remote.getHost(), remote.getPort(), remote.getUser(), remote.getPassword())) {
            client.upload(localPath, remote.getPath() + "/" + remoteFileName);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to push file " + localPath, e);
        }
    }
}
