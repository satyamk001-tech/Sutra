package com.sutra.core.taskengine;

import java.util.UUID;

/**
 * Raised when a workflow run cannot be found for the requested identifier.
 */
public class WorkflowRunNotFoundException extends RuntimeException {

    private final UUID runId;

    public WorkflowRunNotFoundException(UUID runId) {
        super("Workflow run not found: " + runId);
        this.runId = runId;
    }

    public UUID getRunId() {
        return runId;
    }
}
