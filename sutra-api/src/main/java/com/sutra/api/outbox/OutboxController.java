package com.sutra.api.outbox;

import com.sutra.api.run.ExecutionEventResponse;
import com.sutra.core.eventsaudit.OutboxRelayService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * REST endpoints for inspecting outbox lag, dead-letter events, and triggering relay/replay sweeps.
 */
@RestController
@RequestMapping({"/api/outbox", "/api/v1/outbox"})
@ConditionalOnProperty(prefix = "sutra.api.modules.outbox", name = "enabled", havingValue = "true", matchIfMissing = true)
@Tag(name = "Outbox Relay", description = "Inspect transactional outbox backlog, DLQ entries, and manually flush/replay events")
public class OutboxController {

    private final OutboxRelayService outboxRelayService;

    public OutboxController(OutboxRelayService outboxRelayService) {
        this.outboxRelayService = Objects.requireNonNull(
                outboxRelayService, "outboxRelayService must not be null");
    }

    @GetMapping("/stats")
    @Operation(summary = "Get counts of pending and dead-lettered execution events")
    public OutboxStatsResponse stats() {
        return new OutboxStatsResponse(
                outboxRelayService.countPendingOutboxEvents(),
                outboxRelayService.countDeadLetterOutboxEvents()
        );
    }

    @PostMapping("/relay")
    @Operation(summary = "Flush a batch of recorded/pending outbox events")
    public OutboxRelayResponse relay(@RequestParam(name = "batchSize", defaultValue = "50") int batchSize) {
        int relayed = outboxRelayService.relayPendingEvents(batchSize);
        return new OutboxRelayResponse(relayed, outboxRelayService.countPendingOutboxEvents());
    }

    @GetMapping("/dead-letters")
    @Operation(summary = "List dead-lettered execution events awaiting inspection or replay")
    public List<ExecutionEventResponse> listDeadLetters(
            @RequestParam(name = "limit", defaultValue = "25") int limit
    ) {
        return outboxRelayService.listDeadLetterEvents(limit).stream()
                .map(ExecutionEventResponse::from)
                .toList();
    }

    @PostMapping("/dead-letters/{eventId}/replay")
    @Operation(summary = "Requeue a DEAD_LETTERED outbox event back to PENDING for relay")
    public ResponseEntity<OutboxReplayResponse> replayDeadLetter(@PathVariable UUID eventId) {
        boolean requeued = outboxRelayService.replayDeadLetterEvent(eventId);
        if (!requeued) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(new OutboxReplayResponse(eventId, "PENDING"));
    }

    public record OutboxStatsResponse(long pendingCount, long deadLetterCount) {
    }

    public record OutboxRelayResponse(int relayedCount, long remainingPendingCount) {
    }

    public record OutboxReplayResponse(UUID eventId, String outboxStatus) {
    }
}
