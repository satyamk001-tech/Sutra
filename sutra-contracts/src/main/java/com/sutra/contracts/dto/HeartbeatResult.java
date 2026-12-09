package com.sutra.contracts.dto;

import com.sutra.contracts.model.RunStatus;
import java.time.Instant;

/**
 * Result of a fenced worker lease-renewal heartbeat.
 */
public record HeartbeatResult(
        boolean leaseRenewed,
        boolean cancelRequested,
        RunStatus runStatus,
        Instant leaseExpiresAt
) {
    public HeartbeatResult {
        if (runStatus == null) {
            throw new IllegalArgumentException("runStatus must not be null");
        }
    }

    /**
     * Creates a heartbeat result for a successfully renewed task lease.
     */
    public static HeartbeatResult renewed(RunStatus runStatus, Instant leaseExpiresAt) {
        if (leaseExpiresAt == null) {
            throw new IllegalArgumentException("leaseExpiresAt must not be null for renewed lease");
        }
        boolean cancelling = runStatus == RunStatus.CANCELLING || runStatus == RunStatus.CANCELLED;
        return new HeartbeatResult(true, cancelling, runStatus, leaseExpiresAt);
    }

    /**
     * Creates a heartbeat result indicating the worker no longer holds the active lease.
     */
    public static HeartbeatResult lost(boolean cancelRequested, RunStatus runStatus) {
        return new HeartbeatResult(false, cancelRequested, runStatus, null);
    }
}
