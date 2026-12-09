package com.sutra.core.eventsaudit;

import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.OutboxStatus;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Command to append a domain audit event inside an active workflow or task state transaction.
 */
public record RecordExecutionEventCommand(
        AggregateType aggregateType,
        UUID aggregateId,
        UUID runId,
        UUID taskId,
        String eventType,
        Object payload,
        OutboxStatus outboxStatus,
        Instant occurredAt
) {
    public RecordExecutionEventCommand {
        Objects.requireNonNull(aggregateType, "aggregateType must not be null");
        Objects.requireNonNull(aggregateId, "aggregateId must not be null");
        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException("eventType must not be null or blank");
        }
        outboxStatus = outboxStatus != null ? outboxStatus : OutboxStatus.RECORDED;
    }

    public static RecordExecutionEventCommand recorded(
            AggregateType aggregateType,
            UUID aggregateId,
            UUID runId,
            UUID taskId,
            String eventType,
            Object payload,
            Instant occurredAt
    ) {
        return new RecordExecutionEventCommand(
                aggregateType,
                aggregateId,
                runId,
                taskId,
                eventType,
                payload,
                OutboxStatus.RECORDED,
                occurredAt
        );
    }
}
