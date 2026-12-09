package com.sutra.core.workermanagement;

import com.sutra.contracts.model.WorkerStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Public read projection of a registered worker node and its heartbeat liveness metadata.
 */
public record WorkerView(
        UUID id,
        String workerName,
        String host,
        List<String> supportedTaskTypes,
        int maxConcurrency,
        WorkerStatus status,
        Instant registeredAt,
        Instant lastHeartbeatAt,
        Instant stoppedAt
) {
    public WorkerView {
        supportedTaskTypes = supportedTaskTypes != null ? List.copyOf(supportedTaskTypes) : List.of();
    }
}
