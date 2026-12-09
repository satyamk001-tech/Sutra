package com.sutra.core.scheduler;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * Public read projection of a persisted workflow schedule.
 */
public record ScheduleView(
        UUID id,
        UUID workflowId,
        String name,
        ScheduleType scheduleType,
        String cronExpression,
        String zoneId,
        MisfirePolicy misfirePolicy,
        JsonNode inputPayload,
        ScheduleStatus status,
        Instant nextFireAt,
        Instant lastFiredAt,
        UUID lastRunId,
        long fireCount,
        Instant createdAt,
        Instant updatedAt
) {
}
