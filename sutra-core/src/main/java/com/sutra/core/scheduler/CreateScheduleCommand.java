package com.sutra.core.scheduler;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Command payload for creating a one-time, delayed, or recurring cron workflow trigger.
 */
public record CreateScheduleCommand(
        UUID workflowId,
        String name,
        ScheduleType scheduleType,
        String cronExpression,
        String zoneId,
        MisfirePolicy misfirePolicy,
        Instant runAt,
        Duration delay,
        JsonNode inputPayload
) {
    public CreateScheduleCommand {
        Objects.requireNonNull(workflowId, "workflowId must not be null");
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Schedule name must not be blank");
        }
        name = name.trim();
        if (name.length() > 150) {
            throw new IllegalArgumentException("Schedule name must not exceed 150 characters");
        }
        Objects.requireNonNull(scheduleType, "scheduleType must not be null");
        zoneId = (zoneId == null || zoneId.isBlank()) ? "UTC" : zoneId.trim();
        misfirePolicy = misfirePolicy != null ? misfirePolicy : MisfirePolicy.SKIP;
        if (inputPayload == null) {
            inputPayload = JsonNodeFactory.instance.objectNode();
        } else if (!inputPayload.isObject()) {
            throw new IllegalArgumentException("inputPayload must be a JSON object");
        }
    }
}
