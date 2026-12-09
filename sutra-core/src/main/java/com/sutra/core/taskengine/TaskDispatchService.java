package com.sutra.core.taskengine;

import com.sutra.contracts.dto.ClaimedTask;
import com.sutra.contracts.dto.HeartbeatResult;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Public worker-facing gateway for claiming tasks, renewing leases, and reporting outcomes.
 */
public interface TaskDispatchService {

    /**
     * Atomically claims the next eligible ready or retry-scheduled task matching the worker's capabilities.
     */
    Optional<ClaimedTask> claimNextTask(UUID workerId, List<String> supportedTaskTypes, Duration leaseDuration);

    /**
     * Extends an active task lease if the worker holds the current fencing token.
     */
    HeartbeatResult renewLease(UUID taskId, UUID workerId, long fencingToken, Duration leaseDuration);

    /**
     * Marks a leased task as succeeded when the caller holds the active fencing token.
     */
    void completeTask(UUID taskId, UUID workerId, long fencingToken, String outputPayloadJson);

    /**
     * Records task execution failure and schedules a retry or terminal failure when fencing matches.
     */
    void failTask(
            UUID taskId,
            UUID workerId,
            long fencingToken,
            String errorMessage,
            String errorStacktrace,
            boolean retryable
    );
}
