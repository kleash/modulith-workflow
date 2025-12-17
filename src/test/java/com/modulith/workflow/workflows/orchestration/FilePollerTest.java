package com.modulith.workflow.workflows.orchestration;

import com.modulith.workflow.sftp.SftpService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(MockitoExtension.class)
class FilePollerTest {

    @Mock
    private SftpService sftpService;

    @Test
    void pollsOldestLocalFileInPushMode() throws Exception {
        Path dir = Files.createTempDirectory("poller");
        Path second = Files.createFile(dir.resolve("b-file.txt"));
        Path first = Files.createFile(dir.resolve("a-file.txt"));

        WorkflowProperties.WorkflowConfig config = new WorkflowProperties.WorkflowConfig();
        config.setMode("push");
        config.setInboundPath(dir.toString());

        FilePoller poller = new FilePoller(sftpService);

        Optional<Path> result = poller.poll(config);

        assertThat(result).isPresent();
        assertThat(result.get()).isEqualTo(first);
        Files.deleteIfExists(first);
        Files.deleteIfExists(second);
        Files.deleteIfExists(dir);
    }
}
