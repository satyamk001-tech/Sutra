package com.sutra.core.workflow;

/**
 * Directed dependency edge from an upstream step key to a downstream step key.
 */
public record WorkflowEdgeDefinition(
        String fromStepKey,
        String toStepKey
) {
}
