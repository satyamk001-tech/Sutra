package com.sutra.core.taskengine;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.Objects;
import java.util.UUID;

/**
 * Command payload to instantiate a workflow run from an active workflow definition.
 */
public record StartWorkflowRunCommand(
        UUID workflowId,
        String triggerType,
        String idempotencyKey,
        JsonNode inputPayload
) {
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 150;
    private static final int MAX_TRIGGER_TYPE_LENGTH = 32;

    public StartWorkflowRunCommand {
        Objects.requireNonNull(workflowId, "workflowId must not be null");

        triggerType = (triggerType == null || triggerType.isBlank()) ? "API" : triggerType.trim();
        if (triggerType.length() > MAX_TRIGGER_TYPE_LENGTH) {
            throw new IllegalArgumentException(
                    "triggerType must not exceed " + MAX_TRIGGER_TYPE_LENGTH + " characters");
        }

        if (idempotencyKey != null) {
            String trimmed = idempotencyKey.trim();
            if (trimmed.isEmpty()) {
                idempotencyKey = null;
            } else if (trimmed.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
                throw new IllegalArgumentException(
                        "idempotencyKey must not exceed " + MAX_IDEMPOTENCY_KEY_LENGTH + " characters");
            } else {
                idempotencyKey = trimmed;
            }
        }

        if (inputPayload == null) {
            inputPayload = JsonNodeFactory.instance.objectNode();
        } else if (!inputPayload.isObject()) {
            throw new IllegalArgumentException("inputPayload must be a JSON object");
        }
    }
}
