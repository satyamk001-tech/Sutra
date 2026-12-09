package com.sutra.contracts.model;

/**
 * Canonical execution lifecycle states for a workflow run.
 */
public enum RunStatus {
    CREATED,
    RUNNING,
    CANCELLING,
    CANCELLED,
    COMPLETED,
    FAILED;

    /**
     * Returns whether this state is terminal and permits no further transitions.
     */
    public boolean isTerminal() {
        return this == CANCELLED
                || this == COMPLETED
                || this == FAILED;
    }
}
