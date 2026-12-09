package com.sutra.core.taskengine;

import com.sutra.contracts.model.WorkflowStatus;

import java.util.UUID;

/**
 * Raised when attempting to start a run against a non-active workflow definition.
 */
public class WorkflowNotActiveException extends RuntimeException {

    private final UUID workflowId;
    private final WorkflowStatus status;

    public WorkflowNotActiveException(UUID workflowId, WorkflowStatus status) {
        super("Workflow '%s' is %s and cannot start new runs".formatted(workflowId, status));
        this.workflowId = workflowId;
        this.status = status;
    }

    public UUID getWorkflowId() {
        return workflowId;
    }

    public WorkflowStatus getStatus() {
        return status;
    }
}
