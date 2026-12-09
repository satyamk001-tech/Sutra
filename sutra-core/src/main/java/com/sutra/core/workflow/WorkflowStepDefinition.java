package com.sutra.core.workflow;

import com.sutra.contracts.model.RetryPolicy;
import tools.jackson.databind.JsonNode;

/**
 * Step blueprint within a workflow registration request.
 */
public record WorkflowStepDefinition(
        String stepKey,
        String name,
        String taskType,
        JsonNode defaultConfig,
        RetryPolicy retryPolicy,
        String compensationTaskType
) {
    public WorkflowStepDefinition(
            String stepKey,
            String name,
            String taskType,
            JsonNode defaultConfig,
            RetryPolicy retryPolicy
    ) {
        this(stepKey, name, taskType, defaultConfig, retryPolicy, null);
    }
}
