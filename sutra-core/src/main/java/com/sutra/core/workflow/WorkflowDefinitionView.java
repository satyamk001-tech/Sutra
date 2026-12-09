package com.sutra.core.workflow;

import com.sutra.contracts.model.WorkflowStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Public read projection of a registered workflow definition and its DAG graph.
 */
public record WorkflowDefinitionView(
        UUID id,
        String name,
        int version,
        String description,
        WorkflowStatus status,
        Instant createdAt,
        Instant updatedAt,
        List<WorkflowStepView> steps,
        List<WorkflowEdgeView> edges
) {
    public WorkflowDefinitionView {
        steps = steps != null ? List.copyOf(steps) : List.of();
        edges = edges != null ? List.copyOf(edges) : List.of();
    }
}
