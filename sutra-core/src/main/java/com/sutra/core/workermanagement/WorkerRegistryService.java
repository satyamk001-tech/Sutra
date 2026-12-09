package com.sutra.core.workermanagement;

import java.util.List;
import java.util.UUID;

/**
 * Public worker lifecycle gateway for registration, heartbeats, and graceful drain transitions.
 */
public interface WorkerRegistryService {

    /**
     * Registers a worker node with its supported task types and concurrency capacity.
     */
    UUID registerWorker(String workerName, String host, List<String> supportedTaskTypes, int maxConcurrency);

    /**
     * Updates the last-seen heartbeat timestamp for an active worker.
     */
    void recordHeartbeat(UUID workerId);

    /**
     * Transitions a worker into draining status so it stops claiming new work.
     */
    void markDraining(UUID workerId);
}
