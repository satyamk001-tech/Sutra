package com.sutra.core.scheduler;

import java.util.List;
import java.util.UUID;

/**
 * Public boundary facade for managing and firing workflow trigger schedules.
 */
public interface ScheduleService {

    ScheduleView createSchedule(CreateScheduleCommand command);

    ScheduleView getSchedule(UUID scheduleId);

    List<ScheduleView> listSchedules(int limit);

    ScheduleView pauseSchedule(UUID scheduleId);

    ScheduleView resumeSchedule(UUID scheduleId);

    /**
     * Fires due active schedules using {@code FOR UPDATE SKIP LOCKED} and deterministic idempotency keys.
     */
    int fireDueSchedules();
}
