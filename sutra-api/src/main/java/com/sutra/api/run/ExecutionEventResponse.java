package com.sutra.api.run;

import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.OutboxStatus;
import com.sutra.core.eventsaudit.ExecutionEventView;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * HTTP response projection of a recorded execution audit event.
 */
public record ExecutionEventResponse(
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
    public static ExecutionEventResponse from(ExecutionEventView view) {
        return new ExecutionEventResponse(
                view.id(),
                view.eventId(),
                view.aggregateType(),
                view.aggregateId(),
                view.runId(),
                view.taskId(),
                view.eventType(),
                view.payload(),
                view.occurredAt(),
                view.outboxStatus(),
                view.publishedAt()
        );
    }
}
