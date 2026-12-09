package com.sutra.core.workermanagement;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Public worker lifecycle gateway for registration, heartbeats, graceful drain, and dead-worker reaping.
 */
public interface WorkerRegistryService {

    /**
     * Registers a worker node with its supported task types and concurrency capacity.
     */
    UUID registerWorker(String workerName, String host, List<String> supportedTaskTypes, int maxConcurrency);

    /**
     * Updates the last-seen heartbeat timestamp for an active or draining worker.
     */
    void recordHeartbeat(UUID workerId);

    /**
     * Transitions a worker into draining status so it stops claiming new work.
     */
    void markDraining(UUID workerId);

    /**
     * Transitions a worker into stopped status on clean shutdown.
     */
    void markStopped(UUID workerId);

    /**
     * Marks active or draining workers whose heartbeat is older than {@code staleThreshold} as {@code DEAD}.
     */
    int reapDeadWorkers(Duration staleThreshold);

    /**
     * Lists registered workers ordered most-recently-seen first.
     */
    List<WorkerView> listWorkers(int limit);
}
