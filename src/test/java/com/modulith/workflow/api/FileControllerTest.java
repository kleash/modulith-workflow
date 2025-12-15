package com.modulith.workflow.api;

import com.modulith.workflow.workflows.domain.FileDirection;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileControllerTest {

    @Test
    void filtersInboxByWorkflowAndStatus() {
        FileReceipt inboundParsed = FileReceipt.builder()
                .id(1L)
                .workflow("workflow2")
                .direction(FileDirection.INBOUND)
                .status(FileStatus.PARSED)
                .build();
        FileReceipt inboundPending = FileReceipt.builder()
                .id(2L)
                .workflow("workflow3")
                .direction(FileDirection.INBOUND)
                .status(FileStatus.RECEIVED)
                .build();
        FileReceipt outbound = FileReceipt.builder()
                .id(3L)
                .workflow("workflow1")
                .direction(FileDirection.OUTBOUND)
                .status(FileStatus.SENT)
                .build();
        FileReceiptRepository repository = mock(FileReceiptRepository.class);
        when(repository.findAll()).thenReturn(List.of(inboundParsed, inboundPending, outbound));

        FileController controller = new FileController(repository);

        var result = controller.inbox("workflow2", FileStatus.PARSED).getBody();

        assertThat(result).containsExactly(inboundParsed);
    }
}
