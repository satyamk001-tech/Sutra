package com.sutra.core.workflow;

import java.util.UUID;

/**
 * Raised when a workflow definition cannot be found for the requested identifier.
 */
public class WorkflowNotFoundException extends RuntimeException {

    private final UUID workflowId;

    public WorkflowNotFoundException(UUID workflowId) {
        super("Workflow not found: " + workflowId);
        this.workflowId = workflowId;
    }

    public UUID getWorkflowId() {
        return workflowId;
    }
}
