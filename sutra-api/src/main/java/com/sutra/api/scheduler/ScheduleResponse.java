package com.sutra.api.scheduler;

import com.sutra.core.scheduler.MisfirePolicy;
import com.sutra.core.scheduler.ScheduleStatus;
import com.sutra.core.scheduler.ScheduleType;
import com.sutra.core.scheduler.ScheduleView;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * HTTP response projection of a workflow trigger schedule.
 */
public record ScheduleResponse(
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
    public static ScheduleResponse from(ScheduleView view) {
        return new ScheduleResponse(
                view.id(),
                view.workflowId(),
                view.name(),
                view.scheduleType(),
                view.cronExpression(),
                view.zoneId(),
                view.misfirePolicy(),
                view.inputPayload(),
                view.status(),
                view.nextFireAt(),
                view.lastFiredAt(),
                view.lastRunId(),
                view.fireCount(),
                view.createdAt(),
                view.updatedAt()
        );
    }
}
