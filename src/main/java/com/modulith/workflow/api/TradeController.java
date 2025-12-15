package com.modulith.workflow.api;

import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.service.TradeService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/trades")
@RequiredArgsConstructor
public class TradeController {

    private final TradeService tradeService;

    @GetMapping
    public ResponseEntity<List<TradeRecord>> list(@RequestParam(value = "status", required = false) TradeStatus status,
                                                  @RequestParam(value = "fileId", required = false) Long fileId) {
        List<TradeRecord> trades = tradeService.list();
        if (status != null) {
            trades = trades.stream().filter(t -> status.equals(t.getStatus())).collect(java.util.stream.Collectors.toList());
        }
        if (fileId != null) {
            trades = trades.stream()
                    .filter(t -> fileId.equals(t.getFileId()))
                    .collect(java.util.stream.Collectors.toList());
        }
        return ResponseEntity.ok(trades);
    }

    @GetMapping("/{tradeId}")
    public ResponseEntity<TradeRecord> find(@PathVariable String tradeId) {
        return ResponseEntity.ok(
                tradeService.list().stream().filter(t -> t.getTradeId().equals(tradeId))
                        .findFirst()
                        .orElseThrow());
    }
}
