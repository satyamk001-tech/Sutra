package com.sutra.core.workflow;

import java.time.Instant;
import java.util.UUID;

/**
 * Public read projection of a persisted directed edge between workflow steps.
 */
public record WorkflowEdgeView(
        UUID id,
        UUID fromStepId,
        String fromStepKey,
        UUID toStepId,
        String toStepKey,
        Instant createdAt
) {
}
