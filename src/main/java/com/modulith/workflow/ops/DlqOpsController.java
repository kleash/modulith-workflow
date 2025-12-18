package com.modulith.workflow.ops;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;
import java.util.List;

@RestController
@RequestMapping("/ops/dlq")
@RequiredArgsConstructor
@Validated
public class DlqOpsController {

    private final DlqService dlqService;

    @GetMapping("/{topic}")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public List<DlqMessageView> inspect(@PathVariable String topic,
                                        @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return dlqService.inspect(topic, limit);
    }

    @PostMapping("/{topic}/redrive")
    @PreAuthorize("hasAnyRole('OPS_WRITE','OPS_ADMIN')")
    public DlqRedriveResponse redrive(@PathVariable String topic,
                                      @Valid @RequestBody DlqRedriveRequest request) {
        return dlqService.redrive(topic, request);
    }
}
