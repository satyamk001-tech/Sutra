package com.sutra.core.taskengine;

import com.sutra.contracts.model.RunStatus;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Public read projection of a persisted workflow run and its materialized tasks.
 */
public record WorkflowRunView(
        UUID id,
        UUID workflowId,
        RunStatus status,
        String triggerType,
        String idempotencyKey,
        JsonNode inputPayload,
        JsonNode outputPayload,
        String failureReason,
        long version,
        Instant createdAt,
        Instant startedAt,
        Instant completedAt,
        Instant cancelledAt,
        List<TaskView> tasks,
        String tenantId,
        String traceparent
) {
    public WorkflowRunView(
            UUID id,
            UUID workflowId,
            RunStatus status,
            String triggerType,
            String idempotencyKey,
            JsonNode inputPayload,
            JsonNode outputPayload,
            String failureReason,
            long version,
            Instant createdAt,
            Instant startedAt,
            Instant completedAt,
            Instant cancelledAt,
            List<TaskView> tasks
    ) {
        this(
                id,
                workflowId,
                status,
                triggerType,
                idempotencyKey,
                inputPayload,
                outputPayload,
                failureReason,
                version,
                createdAt,
                startedAt,
                completedAt,
                cancelledAt,
                tasks,
                "default",
                null
        );
    }

    public WorkflowRunView {
        tasks = tasks != null ? List.copyOf(tasks) : List.of();
        tenantId = (tenantId == null || tenantId.isBlank()) ? "default" : tenantId;
    }
}
