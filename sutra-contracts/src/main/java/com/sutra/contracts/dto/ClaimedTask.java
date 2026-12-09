package com.sutra.contracts.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Lease-protected task payload returned to a worker upon claiming an eligible task.
 */
public record ClaimedTask(
        UUID taskId,
        UUID runId,
        String stepKey,
        String taskType,
        String inputPayloadJson,
        int attemptNumber,
        int maxAttempts,
        long fencingToken,
        Instant leaseExpiresAt,
        int timeoutSeconds,
        String tenantId,
        String traceparent
) {
    public ClaimedTask {
        if (taskId == null) {
            throw new IllegalArgumentException("taskId must not be null");
        }
        if (runId == null) {
            throw new IllegalArgumentException("runId must not be null");
        }
        if (stepKey == null || stepKey.isBlank()) {
            throw new IllegalArgumentException("stepKey must not be null or blank");
        }
        if (taskType == null || taskType.isBlank()) {
            throw new IllegalArgumentException("taskType must not be null or blank");
        }
        inputPayloadJson = inputPayloadJson == null ? "{}" : inputPayloadJson;
        if (attemptNumber < 1) {
            throw new IllegalArgumentException("attemptNumber must be >= 1, got: " + attemptNumber);
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be >= 1, got: " + maxAttempts);
        }
        if (fencingToken < 1) {
            throw new IllegalArgumentException("fencingToken must be >= 1, got: " + fencingToken);
        }
        if (leaseExpiresAt == null) {
            throw new IllegalArgumentException("leaseExpiresAt must not be null");
        }
        if (timeoutSeconds < 1) {
            throw new IllegalArgumentException("timeoutSeconds must be >= 1, got: " + timeoutSeconds);
        }
        tenantId = (tenantId == null || tenantId.isBlank()) ? "default" : tenantId;
    }

    public ClaimedTask(
            UUID taskId,
            UUID runId,
            String stepKey,
            String taskType,
            String inputPayloadJson,
            int attemptNumber,
            int maxAttempts,
            long fencingToken,
            Instant leaseExpiresAt
    ) {
        this(taskId, runId, stepKey, taskType, inputPayloadJson,
                attemptNumber, maxAttempts, fencingToken, leaseExpiresAt, 300, "default", null);
    }

    public ClaimedTask(
            UUID taskId,
            UUID runId,
            String stepKey,
            String taskType,
            String inputPayloadJson,
            int attemptNumber,
            int maxAttempts,
            long fencingToken,
            Instant leaseExpiresAt,
            int timeoutSeconds
    ) {
        this(taskId, runId, stepKey, taskType, inputPayloadJson,
                attemptNumber, maxAttempts, fencingToken, leaseExpiresAt, timeoutSeconds, "default", null);
    }
}
