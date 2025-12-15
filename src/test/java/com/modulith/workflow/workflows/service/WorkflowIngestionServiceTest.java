package com.modulith.workflow.workflows.service;

import com.modulith.workflow.alerts.service.AlertService;
import com.modulith.workflow.platform.util.ChecksumService;
import com.modulith.workflow.storage.StorageService;
import com.modulith.workflow.workflows.config.WorkflowProperties;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WorkflowIngestionServiceTest {

    @Mock
    private FileReceiptRepository fileReceiptRepository;
    @Mock
    private StorageService storageService;
    @Mock
    private WorkflowLauncher workflowLauncher;
    @Mock
    private AlertService alertService;

    private final ChecksumService checksumService = new ChecksumService();
    private WorkflowProperties properties;

    @InjectMocks
    private WorkflowIngestionService ingestionService;

    @BeforeEach
    void setUp() {
        properties = new WorkflowProperties();
        properties.getWorkflow1().setSlaTime("08:00");
        ingestionService = new WorkflowIngestionService(properties, fileReceiptRepository, checksumService, storageService, workflowLauncher, alertService);
    }

    @Test
    void ingestWorkflow2StoresAndLaunches() throws Exception {
        Path tmp = Files.createTempFile("ingest-w2", ".txt");
        Files.writeString(tmp, "data");
        when(fileReceiptRepository.findByChecksum(any())).thenReturn(Optional.empty());
        when(storageService.store(any(), any())).thenReturn("workflow2/raw/file");
        when(fileReceiptRepository.save(any())).thenAnswer(invocation -> {
            FileReceipt receipt = invocation.getArgument(0);
            if (receipt.getId() == null) {
                receipt.setId(1L);
            }
            return receipt;
        });
        var instance = com.modulith.workflow.workflows.domain.WorkflowInstance.builder()
                .activitiInstanceId("pi-123")
                .build();
        when(workflowLauncher.start(eq("workflow2"), anyString(), any(Map.class))).thenReturn(instance);

        FileReceipt receipt = ingestionService.ingestWorkflow2(tmp);

        assertThat(receipt.getS3Key()).isEqualTo("workflow2/raw/file");
        assertThat(receipt.getStatus()).isEqualTo(com.modulith.workflow.workflows.domain.FileStatus.STORED);
        verify(workflowLauncher).start(eq("workflow2"), contains("workflow2-"), any(Map.class));
    }

    @Test
    void duplicateChecksumShortCircuits() throws Exception {
        Path tmp = Files.createTempFile("ingest-dupe", ".txt");
        Files.writeString(tmp, "data2");
        FileReceipt existing = FileReceipt.builder().id(10L).checksum("abc").build();
        when(fileReceiptRepository.findByChecksum(any())).thenReturn(Optional.of(existing));

        FileReceipt returned = ingestionService.ingestWorkflow3(tmp);

        assertThat(returned).isSameAs(existing);
        verifyNoInteractions(storageService);
        verifyNoInteractions(workflowLauncher);
    }
}
