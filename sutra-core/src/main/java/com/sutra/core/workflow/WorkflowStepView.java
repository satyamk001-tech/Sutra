package com.sutra.core.workflow;

import com.sutra.contracts.model.RetryPolicy;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

/**
 * Public read projection of a persisted workflow step definition.
 */
public record WorkflowStepView(
        UUID id,
        String stepKey,
        String name,
        String taskType,
        JsonNode defaultConfig,
        RetryPolicy retryPolicy,
        Instant createdAt,
        String compensationTaskType
) {
    public WorkflowStepView(
            UUID id,
            String stepKey,
            String name,
            String taskType,
            JsonNode defaultConfig,
            RetryPolicy retryPolicy,
            Instant createdAt
    ) {
        this(id, stepKey, name, taskType, defaultConfig, retryPolicy, createdAt, null);
    }
}
