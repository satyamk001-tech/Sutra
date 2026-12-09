package com.sutra.core.scheduler;

/**
 * Behavior applied when a recurring cron trigger misses one or more scheduled windows.
 */
public enum MisfirePolicy {
    FIRE_NOW,
    SKIP
}
