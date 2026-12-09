package com.sutra.core.taskengine;

import com.sutra.contracts.model.RetryPolicy;
import com.sutra.contracts.model.TaskStatus;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Public read projection of a concrete task instance belonging to a workflow run.
 */
public record TaskView(
        UUID id,
        UUID runId,
        UUID stepId,
        String stepKey,
        String taskType,
        TaskStatus status,
        JsonNode inputPayload,
        JsonNode outputPayload,
        int attemptCount,
        RetryPolicy retryPolicy,
        int remainingDependencies,
        long fencingToken,
        UUID claimedByWorkerId,
        Instant leaseExpiresAt,
        Instant lastHeartbeatAt,
        Instant nextAttemptAt,
        String lastError,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt,
        Instant updatedAt,
        List<TaskAttemptView> attempts
) {
    public TaskView {
        attempts = attempts != null ? List.copyOf(attempts) : List.of();
    }

    public TaskView(
            UUID id,
            UUID runId,
            UUID stepId,
            String stepKey,
            String taskType,
            TaskStatus status,
            JsonNode inputPayload,
            JsonNode outputPayload,
            int attemptCount,
            RetryPolicy retryPolicy,
            int remainingDependencies,
            long fencingToken,
            UUID claimedByWorkerId,
            Instant leaseExpiresAt,
            Instant lastHeartbeatAt,
            Instant nextAttemptAt,
            String lastError,
            Instant createdAt,
            Instant startedAt,
            Instant finishedAt,
            Instant updatedAt
    ) {
        this(
                id, runId, stepId, stepKey, taskType, status, inputPayload, outputPayload,
                attemptCount, retryPolicy, remainingDependencies, fencingToken,
                claimedByWorkerId, leaseExpiresAt, lastHeartbeatAt, nextAttemptAt,
                lastError, createdAt, startedAt, finishedAt, updatedAt, List.of()
        );
    }
}
