package com.sutra.contracts.model;

/**
 * Canonical execution lifecycle states for an individual task attempt.
 */
public enum AttemptStatus {
    RUNNING,
    SUCCEEDED,
    FAILED,
    TIMED_OUT,
    CANCELLED
}
