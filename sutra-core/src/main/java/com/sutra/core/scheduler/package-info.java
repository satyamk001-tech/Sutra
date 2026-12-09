/**
 * Workflow trigger scheduling module for one-time, delayed, and recurring cron execution.
 */
@ApplicationModule(
    displayName = "Workflow Scheduler",
    allowedDependencies = {"workflow", "taskengine", "eventsaudit", "common"}
)
package com.sutra.core.scheduler;

import org.springframework.modulith.ApplicationModule;
