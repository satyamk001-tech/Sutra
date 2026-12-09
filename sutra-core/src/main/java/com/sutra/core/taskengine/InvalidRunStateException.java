package com.sutra.core.taskengine;

import com.sutra.contracts.model.RunStatus;

import java.util.UUID;

/**
 * Raised when a workflow run operation is disallowed by the run's current status.
 */
public class InvalidRunStateException extends RuntimeException {

    private final UUID runId;
    private final RunStatus currentStatus;

    public InvalidRunStateException(UUID runId, RunStatus currentStatus, String message) {
        super(message);
        this.runId = runId;
        this.currentStatus = currentStatus;
    }

    public UUID getRunId() {
        return runId;
    }

    public RunStatus getCurrentStatus() {
        return currentStatus;
    }
}
