package com.sutra.core.workflow;

import java.util.List;

/**
 * Raised when a workflow definition fails structural or static DAG validation.
 */
public class InvalidWorkflowDefinitionException extends RuntimeException {

    private final List<String> violations;

    public InvalidWorkflowDefinitionException(List<String> violations) {
        super("Invalid workflow definition: " + String.join("; ", violations));
        this.violations = List.copyOf(violations);
    }

    public List<String> getViolations() {
        return violations;
    }
}
