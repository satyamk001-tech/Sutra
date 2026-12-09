package com.sutra.core.taskengine;

import com.sutra.contracts.model.AttemptStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable read projection of an individual execution attempt row from {@code task_attempts}.
 */
public record TaskAttemptView(
        UUID id,
        UUID taskId,
        UUID runId,
        int attemptNumber,
        long fencingToken,
        UUID workerId,
        AttemptStatus status,
        Instant startedAt,
        Instant finishedAt,
        Long durationMs,
        String errorMessage
) {
}
