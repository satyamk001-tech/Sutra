package com.sutra.core.eventsaudit;

import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.OutboxStatus;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable read projection of an entry in {@code execution_events}.
 */
public record ExecutionEventView(
        long id,
        UUID eventId,
        AggregateType aggregateType,
        UUID aggregateId,
        UUID runId,
        UUID taskId,
        String eventType,
        JsonNode payload,
        Instant occurredAt,
        OutboxStatus outboxStatus,
        Instant publishedAt
) {
}
