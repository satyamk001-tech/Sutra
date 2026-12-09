package com.sutra.core.workflow;

/**
 * Raised when attempting to register an already existing immutable {@code (name, version)} workflow.
 */
public class DuplicateWorkflowVersionException extends RuntimeException {

    private final String workflowName;
    private final int version;

    public DuplicateWorkflowVersionException(String workflowName, int version) {
        super("Workflow '%s' version %d already exists".formatted(workflowName, version));
        this.workflowName = workflowName;
        this.version = version;
    }

    public String getWorkflowName() {
        return workflowName;
    }

    public int getVersion() {
        return version;
    }
}
