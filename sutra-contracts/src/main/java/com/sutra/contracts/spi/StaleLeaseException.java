package com.sutra.contracts.spi;

import java.util.UUID;

/**
 * Exception raised when a worker attempts a lease-fenced operation with a stale fencing token
 * or after losing task ownership.
 */
public class StaleLeaseException extends RuntimeException {

    private final UUID taskId;
    private final long fencingToken;

    public StaleLeaseException(UUID taskId, long fencingToken) {
        super("Stale lease for task " + taskId + " with fencing token " + fencingToken);
        this.taskId = taskId;
        this.fencingToken = fencingToken;
    }

    public StaleLeaseException(UUID taskId, long fencingToken, String message) {
        super(message);
        this.taskId = taskId;
        this.fencingToken = fencingToken;
    }

    /**
     * Returns the identifier of the task whose lease was lost or fenced.
     */
    public UUID getTaskId() {
        return taskId;
    }

    /**
     * Returns the stale fencing token supplied by the worker.
     */
    public long getFencingToken() {
        return fencingToken;
    }
}
