package com.sutra.core.taskengine;

/**
 * Public recovery gateway for sweeping expired worker task leases.
 */
public interface LeaseRecoveryService {

    /**
     * Reclaims running tasks whose leases have expired and schedules retries or terminal failure cascades.
     */
    int recoverExpiredLeases();
}
