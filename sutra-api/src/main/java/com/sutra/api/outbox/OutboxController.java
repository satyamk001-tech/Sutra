package com.sutra.api.outbox;

import com.sutra.core.eventsaudit.OutboxRelayService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * REST endpoints for inspecting outbox lag and triggering manual relay sweeps.
 */
@RestController
@RequestMapping("/api/outbox")
@ConditionalOnProperty(prefix = "sutra.api.modules.outbox", name = "enabled", havingValue = "true", matchIfMissing = true)
@Tag(name = "Outbox Relay", description = "Inspect transactional outbox backlog and manually flush events")
public class OutboxController {

    private final OutboxRelayService outboxRelayService;

    public OutboxController(OutboxRelayService outboxRelayService) {
        this.outboxRelayService = Objects.requireNonNull(
                outboxRelayService, "outboxRelayService must not be null");
    }

    @GetMapping("/stats")
    @Operation(summary = "Get count of execution events awaiting outbox publication")
    public OutboxStatsResponse stats() {
        return new OutboxStatsResponse(outboxRelayService.countPendingOutboxEvents());
    }

    @PostMapping("/relay")
    @Operation(summary = "Flush a batch of recorded/pending outbox events")
    public OutboxRelayResponse relay(@RequestParam(name = "batchSize", defaultValue = "50") int batchSize) {
        int relayed = outboxRelayService.relayPendingEvents(batchSize);
        return new OutboxRelayResponse(relayed, outboxRelayService.countPendingOutboxEvents());
    }

    public record OutboxStatsResponse(long pendingCount) {
    }

    public record OutboxRelayResponse(int relayedCount, long remainingPendingCount) {
    }
}
