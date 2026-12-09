package com.sutra.contracts.model;

/**
 * Canonical liveness and scheduling states for a registered worker node.
 */
public enum WorkerStatus {
    ACTIVE,
    DRAINING,
    DEAD,
    STOPPED
}
