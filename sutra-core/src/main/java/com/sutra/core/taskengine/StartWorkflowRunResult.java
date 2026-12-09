package com.sutra.core.taskengine;

import java.util.Objects;

/**
 * Result of starting a workflow run, indicating whether a new run was created or replayed via idempotency.
 */
public record StartWorkflowRunResult(
        WorkflowRunView run,
        boolean created
) {
    public StartWorkflowRunResult {
        Objects.requireNonNull(run, "run must not be null");
    }
}
