package com.sutra.contracts.event;

import com.sutra.contracts.model.AggregateType;
import java.time.Instant;
import java.util.UUID;

/**
 * Immutable domain event contract recorded atomically during workflow, run, task, and worker transitions.
 */
public interface SutraDomainEvent {

    UUID eventId();

    AggregateType aggregateType();

    UUID aggregateId();

    UUID runId();

    UUID taskId();

    String eventType();

    Instant occurredAt();

    String payloadJson();
}
