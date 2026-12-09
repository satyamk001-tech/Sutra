package com.sutra.contracts.spi;

import java.util.UUID;

/**
 * Immutable execution context delivered to a {@link TaskHandler} for a claimed task attempt.
 */
public record TaskContext(
        UUID runId,
        UUID taskId,
        String stepKey,
        String taskType,
        int attemptNumber,
        long fencingToken,
        String idempotencyKey,
        String inputPayloadJson
) {
    public TaskContext {
        if (runId == null) {
            throw new IllegalArgumentException("runId must not be null");
        }
        if (taskId == null) {
            throw new IllegalArgumentException("taskId must not be null");
        }
        if (stepKey == null || stepKey.isBlank()) {
            throw new IllegalArgumentException("stepKey must not be null or blank");
        }
        if (taskType == null || taskType.isBlank()) {
            throw new IllegalArgumentException("taskType must not be null or blank");
        }
        if (attemptNumber < 1) {
            throw new IllegalArgumentException("attemptNumber must be >= 1, got: " + attemptNumber);
        }
        if (fencingToken < 1) {
            throw new IllegalArgumentException("fencingToken must be >= 1, got: " + fencingToken);
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey must not be null or blank");
        }
        if (inputPayloadJson == null) {
            throw new IllegalArgumentException("inputPayloadJson must not be null");
        }
    }
}
