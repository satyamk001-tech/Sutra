package com.sutra.worker;

import com.sutra.contracts.dto.ClaimedTask;
import com.sutra.core.taskengine.TaskDispatchService;
import com.sutra.core.workermanagement.WorkerRegistryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates worker registration, liveness heartbeats, and concurrent task polling loops.
 */
@Component
public class SutraWorkerRunner implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SutraWorkerRunner.class);

    private final WorkerRegistryService workerRegistryService;
    private final TaskDispatchService taskDispatchService;
    private final TaskHandlerRegistry taskHandlerRegistry;
    private final WorkerTaskExecutor workerTaskExecutor;
    private final WorkerProperties properties;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile UUID workerId;
    private ExecutorService taskPool;
    private ScheduledExecutorService workerHeartbeatScheduler;
    private Thread pollingThread;

    public SutraWorkerRunner(
            WorkerRegistryService workerRegistryService,
            TaskDispatchService taskDispatchService,
            TaskHandlerRegistry taskHandlerRegistry,
            WorkerTaskExecutor workerTaskExecutor,
            WorkerProperties properties
    ) {
        this.workerRegistryService = Objects.requireNonNull(
                workerRegistryService, "workerRegistryService must not be null");
        this.taskDispatchService = Objects.requireNonNull(
                taskDispatchService, "taskDispatchService must not be null");
        this.taskHandlerRegistry = Objects.requireNonNull(
                taskHandlerRegistry, "taskHandlerRegistry must not be null");
        this.workerTaskExecutor = Objects.requireNonNull(
                workerTaskExecutor, "workerTaskExecutor must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    @Override
    public void start() {
        if (!properties.isEnabled() || !running.compareAndSet(false, true)) {
            return;
        }

        List<String> supportedTypes = taskHandlerRegistry.supportedTaskTypes();
        if (supportedTypes.isEmpty()) {
            log.info("SUTRA worker '{}' started with zero registered TaskHandlers; polling is idle",
                    properties.getWorkerName());
            return;
        }

        int maxConcurrency = Math.max(1, properties.getMaxConcurrency());
        this.workerId = workerRegistryService.registerWorker(
                properties.getWorkerName(),
                resolveHostname(),
                supportedTypes,
                maxConcurrency
        );
        log.info("Registered SUTRA worker id={}, name={}, maxConcurrency={}, supportedTaskTypes={}",
                workerId, properties.getWorkerName(), maxConcurrency, supportedTypes);

        this.taskPool = Executors.newFixedThreadPool(maxConcurrency, runnable -> {
            Thread thread = new Thread(runnable, "sutra-task-exec");
            thread.setDaemon(false);
            return thread;
        });

        this.workerHeartbeatScheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "sutra-worker-liveness");
            thread.setDaemon(true);
            return thread;
        });
        long workerHeartbeatMs = Math.max(1000L, properties.getWorkerHeartbeatInterval().toMillis());
        workerHeartbeatScheduler.scheduleAtFixedRate(
                () -> recordWorkerHeartbeatSafely(workerId),
                workerHeartbeatMs,
                workerHeartbeatMs,
                TimeUnit.MILLISECONDS
        );

        Semaphore concurrencySlots = new Semaphore(maxConcurrency);
        this.pollingThread = new Thread(
                () -> pollLoop(workerId, supportedTypes, concurrencySlots),
                "sutra-worker-poller"
        );
        this.pollingThread.start();
    }

    private void pollLoop(UUID activeWorkerId, List<String> supportedTypes, Semaphore concurrencySlots) {
        long pollIntervalMs = Math.max(25L, properties.getPollInterval().toMillis());
        while (running.get()) {
            boolean acquired = false;
            try {
                concurrencySlots.acquire();
                acquired = true;
                if (!running.get()) {
                    concurrencySlots.release();
                    break;
                }

                Optional<ClaimedTask> claimed = taskDispatchService.claimNextTask(
                        activeWorkerId,
                        supportedTypes,
                        properties.getLeaseDuration()
                );
                if (claimed.isPresent()) {
                    ClaimedTask task = claimed.get();
                    taskPool.submit(() -> {
                        try {
                            workerTaskExecutor.executeClaimedTask(activeWorkerId, task);
                        } finally {
                            concurrencySlots.release();
                        }
                    });
                    acquired = false;
                } else {
                    concurrencySlots.release();
                    acquired = false;
                    Thread.sleep(pollIntervalMs);
                }
            } catch (InterruptedException ex) {
                if (acquired) {
                    concurrencySlots.release();
                }
                if (!running.get()) {
                    Thread.currentThread().interrupt();
                    break;
                }
            } catch (Exception ex) {
                if (acquired) {
                    concurrencySlots.release();
                }
                log.warn("Worker poll iteration failed: {}", ex.getMessage());
                try {
                    Thread.sleep(pollIntervalMs);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    private void recordWorkerHeartbeatSafely(UUID activeWorkerId) {
        try {
            workerRegistryService.recordHeartbeat(activeWorkerId);
        } catch (Exception ex) {
            log.warn("Failed recording worker liveness heartbeat for worker {}: {}",
                    activeWorkerId, ex.getMessage());
        }
    }

    private static String resolveHostname() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception ex) {
            return "unknown-host";
        }
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        UUID activeWorkerId = this.workerId;
        if (activeWorkerId != null) {
            try {
                workerRegistryService.markDraining(activeWorkerId);
            } catch (Exception ex) {
                log.warn("Failed marking worker {} draining: {}", activeWorkerId, ex.getMessage());
            }
        }
        if (pollingThread != null) {
            pollingThread.interrupt();
        }
        if (workerHeartbeatScheduler != null) {
            workerHeartbeatScheduler.shutdownNow();
        }
        if (taskPool != null) {
            taskPool.shutdown();
            try {
                if (!taskPool.awaitTermination(15, TimeUnit.SECONDS)) {
                    taskPool.shutdownNow();
                }
            } catch (InterruptedException ex) {
                taskPool.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        if (activeWorkerId != null) {
            try {
                workerRegistryService.markStopped(activeWorkerId);
            } catch (Exception ex) {
                log.warn("Failed marking worker {} stopped: {}", activeWorkerId, ex.getMessage());
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public boolean isAutoStartup() {
        return properties.isEnabled();
    }
}
