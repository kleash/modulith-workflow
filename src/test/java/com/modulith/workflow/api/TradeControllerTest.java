package com.modulith.workflow.api;

import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.service.TradeService;
import com.modulith.workflow.workflows.domain.FileReceipt;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TradeControllerTest {

    @Test
    void filtersTradesByStatusAndFile() {
        FileReceipt file = FileReceipt.builder().id(1L).build();
        TradeRecord acked = TradeRecord.builder()
                .tradeId("T1")
                .status(TradeStatus.ACKED)
                .fileReceipt(file)
                .build();
        TradeRecord failed = TradeRecord.builder()
                .tradeId("T2")
                .status(TradeStatus.FAILED)
                .fileReceipt(file)
                .build();
        TradeService tradeService = mock(TradeService.class);
        when(tradeService.list()).thenReturn(List.of(acked, failed));

        TradeController controller = new TradeController(tradeService);

        var result = controller.list(TradeStatus.ACKED, 1L).getBody();

        assertThat(result).containsExactly(acked);
    }
}
