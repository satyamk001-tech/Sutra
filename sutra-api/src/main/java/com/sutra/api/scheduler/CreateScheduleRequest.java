package com.sutra.api.scheduler;

import com.sutra.core.scheduler.CreateScheduleCommand;
import com.sutra.core.scheduler.MisfirePolicy;
import com.sutra.core.scheduler.ScheduleType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * HTTP request payload for scheduling recurring cron, delayed, or one-time workflow triggers.
 */
public record CreateScheduleRequest(
        @NotBlank(message = "Schedule name must not be blank")
        @Size(max = 150, message = "Schedule name must not exceed 150 characters")
        String name,

        @NotNull(message = "scheduleType is required")
        ScheduleType scheduleType,

        String cronExpression,

        String zoneId,

        MisfirePolicy misfirePolicy,

        Instant runAt,

        Long delaySeconds,

        JsonNode inputPayload
) {
    public CreateScheduleCommand toCommand(UUID workflowId) {
        Duration delay = delaySeconds != null ? Duration.ofSeconds(delaySeconds) : null;
        return new CreateScheduleCommand(
                workflowId,
                name,
                scheduleType,
                cronExpression,
                zoneId,
                misfirePolicy,
                runAt,
                delay,
                inputPayload
        );
    }
}
