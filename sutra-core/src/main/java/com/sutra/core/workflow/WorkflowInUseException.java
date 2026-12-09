package com.sutra.core.workflow;

import java.util.UUID;

/**
 * Thrown when attempting to delete a workflow definition referenced by runs or schedules.
 */
public class WorkflowInUseException extends RuntimeException {

    private final UUID workflowId;

    public WorkflowInUseException(UUID workflowId) {
        super("Workflow " + workflowId + " cannot be deleted because runs or schedules reference it; archive it instead");
        this.workflowId = workflowId;
    }

    public UUID getWorkflowId() {
        return workflowId;
    }
}
