package com.sutra.core.workflow;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Command payload for registering an immutable, DAG-validated workflow definition.
 */
public record RegisterWorkflowCommand(
        String name,
        Integer version,
        String description,
        List<WorkflowStepDefinition> steps,
        List<WorkflowEdgeDefinition> edges
) {
    public RegisterWorkflowCommand {
        steps = steps != null ? Collections.unmodifiableList(new ArrayList<>(steps)) : List.of();
        edges = edges != null ? Collections.unmodifiableList(new ArrayList<>(edges)) : List.of();
    }
}
