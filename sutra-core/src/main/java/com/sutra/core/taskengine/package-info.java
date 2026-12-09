/**
 * Task execution, leasing, and retry orchestration module.
 */
@ApplicationModule(
    displayName = "Task Engine",
    allowedDependencies = {"workflow", "common"}
)
package com.sutra.core.taskengine;

import org.springframework.modulith.ApplicationModule;
