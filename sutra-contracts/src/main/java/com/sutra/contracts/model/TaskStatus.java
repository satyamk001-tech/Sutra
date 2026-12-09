package com.sutra.contracts.model;

/**
 * Canonical execution lifecycle states for a workflow task instance.
 */
public enum TaskStatus {
    PENDING,
    READY,
    RUNNING,
    RETRY_SCHEDULED,
    SUCCEEDED,
    FAILED,
    UPSTREAM_FAILED,
    CANCELLED;

    /**
     * Returns whether this state is terminal and permits no further transitions.
     */
    public boolean isTerminal() {
        return this == SUCCEEDED
                || this == FAILED
                || this == UPSTREAM_FAILED
                || this == CANCELLED;
    }
}
