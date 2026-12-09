package com.sutra.core.scheduler;

import java.util.UUID;

/**
 * Raised when a workflow schedule cannot be found for the requested identifier.
 */
public class ScheduleNotFoundException extends RuntimeException {

    private final UUID scheduleId;

    public ScheduleNotFoundException(UUID scheduleId) {
        super("Workflow schedule not found: " + scheduleId);
        this.scheduleId = scheduleId;
    }

    public UUID getScheduleId() {
        return scheduleId;
    }
}
