package com.sutra.api.recovery;

import com.sutra.core.taskengine.LeaseRecoveryService;
import com.sutra.core.workermanagement.WorkerRegistryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Duration;
import java.util.Objects;

/**
 * Scheduled control-plane sweepers reclaiming expired task leases and dead worker registrations.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "sutra.recovery.enabled", havingValue = "true", matchIfMissing = true)
public class RecoverySweeperJob {

    private static final Logger log = LoggerFactory.getLogger(RecoverySweeperJob.class);

    private final LeaseRecoveryService leaseRecoveryService;
    private final WorkerRegistryService workerRegistryService;
    private final Duration staleWorkerThreshold;

    public RecoverySweeperJob(
            LeaseRecoveryService leaseRecoveryService,
            WorkerRegistryService workerRegistryService,
            @Value("${sutra.recovery.worker-stale-threshold:30s}") Duration staleWorkerThreshold
    ) {
        this.leaseRecoveryService = Objects.requireNonNull(
                leaseRecoveryService, "leaseRecoveryService must not be null");
        this.workerRegistryService = Objects.requireNonNull(
                workerRegistryService, "workerRegistryService must not be null");
        this.staleWorkerThreshold = Objects.requireNonNull(
                staleWorkerThreshold, "staleWorkerThreshold must not be null");
    }

    @Scheduled(fixedDelayString = "${sutra.recovery.sweep-interval:5s}")
    public void sweep() {
        int recoveredLeases = leaseRecoveryService.recoverExpiredLeases();
        int reapedWorkers = workerRegistryService.reapDeadWorkers(staleWorkerThreshold);
        if (recoveredLeases > 0 || reapedWorkers > 0) {
            log.info("Recovery sweep completed: recoveredLeases={}, reapedWorkers={}",
                    recoveredLeases, reapedWorkers);
        }
    }
}
