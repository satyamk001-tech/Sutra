package com.sutra.api.scheduler;

import com.sutra.core.scheduler.ScheduleService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.Objects;

/**
 * Periodically checks {@code workflow_schedules} for due triggers and instantiates workflow runs.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "sutra.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulePollerJob {

    private static final Logger log = LoggerFactory.getLogger(SchedulePollerJob.class);

    private final ScheduleService scheduleService;

    public SchedulePollerJob(ScheduleService scheduleService) {
        this.scheduleService = Objects.requireNonNull(scheduleService, "scheduleService must not be null");
    }

    @Scheduled(fixedDelayString = "${sutra.scheduler.poll-interval:2s}")
    public void pollDueSchedules() {
        int fired = scheduleService.fireDueSchedules();
        if (fired > 0) {
            log.info("Fired {} scheduled workflow trigger(s)", fired);
        }
    }
}
