package com.modulith.workflow.workflows.service;

import com.modulith.workflow.platform.util.ChecksumService;
import com.modulith.workflow.sftp.SftpService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class Workflow1ServiceTest {

    @Mock
    FileReceiptRepository fileReceiptRepository;
    @Mock
    StorageService storageService;
    @Mock
    SftpService sftpService;
    @Mock
    ArtifactService artifactService;
    @Spy
    ChecksumService checksumService;

    @InjectMocks
    Workflow1Service workflow1Service;

    @Test
    void transformSetsStatusAndStores() throws Exception {
        Path tmp = Files.createTempFile("w1", ".txt");
        Files.writeString(tmp, "hello");
        FileReceipt receipt = FileReceipt.builder().fileName("sample.txt").build();
        when(storageService.buildKey(anyString(), anyString())).thenReturn("workflow1/transformed/sample.txt");
        when(storageService.store(any(Path.class), anyString())).thenReturn("workflow1/transformed/sample.txt");
        when(fileReceiptRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Path result = workflow1Service.transform(receipt, tmp);

        assertThat(result).exists();
        assertThat(receipt.getStatus()).isEqualTo(FileStatus.TRANSFORMED);
        assertThat(receipt.getTransformedKey()).isNotEmpty();
        verify(storageService).store(any(Path.class), anyString());
        verify(fileReceiptRepository).save(any());
    }

    @Test
    void sendToFideMarksSent() {
        Path local = Path.of("build/tmp/fide.dat");
        FileReceipt receipt = FileReceipt.builder().fileName("sample.txt").build();
        WorkflowProperties.Remote remote = new WorkflowProperties.Remote();
        remote.setHost("localhost");
        remote.setPath("/upload");
        when(fileReceiptRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        workflow1Service.sendToFide(receipt, local, remote, "sample.txt");

        assertThat(receipt.getStatus()).isEqualTo(FileStatus.SENT);
        verify(sftpService).pushFile(local, remote, "sample.txt");
        verify(fileReceiptRepository).save(receipt);
    }
}
