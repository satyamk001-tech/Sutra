package com.sutra.worker;

import com.sutra.contracts.dto.ClaimedTask;
import com.sutra.contracts.dto.HeartbeatResult;
import com.sutra.contracts.spi.StaleLeaseException;
import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskExecutionException;
import com.sutra.contracts.spi.TaskHandler;
import com.sutra.contracts.spi.TaskResult;
import com.sutra.core.taskengine.TaskDispatchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Executes claimed tasks outside database transactions while maintaining fenced lease heartbeats.
 */
@Component
public class WorkerTaskExecutor implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(WorkerTaskExecutor.class);

    private final TaskHandlerRegistry handlerRegistry;
    private final TaskDispatchService taskDispatchService;
    private final WorkerProperties properties;
    private final ScheduledExecutorService heartbeatScheduler;

    public WorkerTaskExecutor(
            TaskHandlerRegistry handlerRegistry,
            TaskDispatchService taskDispatchService,
            WorkerProperties properties
    ) {
        this.handlerRegistry = Objects.requireNonNull(handlerRegistry, "handlerRegistry must not be null");
        this.taskDispatchService = Objects.requireNonNull(
                taskDispatchService, "taskDispatchService must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        int poolSize = Math.max(2, properties.getMaxConcurrency());
        this.heartbeatScheduler = Executors.newScheduledThreadPool(poolSize, runnable -> {
            Thread thread = new Thread(runnable, "sutra-lease-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void executeClaimedTask(UUID workerId, ClaimedTask task) {
        Objects.requireNonNull(workerId, "workerId must not be null");
        Objects.requireNonNull(task, "task must not be null");

        Map<String, String> previousMdc = MDC.getCopyOfContextMap();
        Map<String, String> taskMdc = buildTaskMdc(previousMdc, workerId, task);
        MDC.setContextMap(taskMdc);
        try {
            runClaimedTask(workerId, task, taskMdc);
        } finally {
            restoreMdc(previousMdc);
        }
    }

    private void runClaimedTask(UUID workerId, ClaimedTask task, Map<String, String> taskMdc) {

        Optional<TaskHandler> handlerOpt = handlerRegistry.findHandler(task.taskType());
        if (handlerOpt.isEmpty()) {
            reportFailureSafely(
                    task,
                    workerId,
                    "No TaskHandler registered for taskType '" + task.taskType() + "'",
                    null,
                    false
            );
            return;
        }

        TaskHandler handler = handlerOpt.get();
        String idempotencyKey = task.runId() + ":" + task.taskId();
        TaskContext context = new TaskContext(
                task.runId(),
                task.taskId(),
                task.stepKey(),
                task.taskType(),
                task.attemptNumber(),
                task.fencingToken(),
                idempotencyKey,
                task.inputPayloadJson()
        );

        Thread executionThread = Thread.currentThread();
        AtomicBoolean leaseLostOrCancelled = new AtomicBoolean(false);
        AtomicBoolean timedOut = new AtomicBoolean(false);
        long intervalMs = Math.max(100L, properties.getLeaseHeartbeatInterval().toMillis());
        long timeoutMs = Math.max(1000L, task.timeoutSeconds() * 1000L);

        ScheduledFuture<?> heartbeatFuture = heartbeatScheduler.scheduleAtFixedRate(
                () -> runWithMdc(taskMdc, () -> sendHeartbeat(workerId, task, leaseLostOrCancelled, executionThread)),
                intervalMs,
                intervalMs,
                TimeUnit.MILLISECONDS
        );

        ScheduledFuture<?> timeoutFuture = heartbeatScheduler.schedule(
                () -> runWithMdc(taskMdc, () -> {
                    if (!leaseLostOrCancelled.get() && timedOut.compareAndSet(false, true)) {
                        log.warn("Task {} (token={}) exceeded step timeout of {}s; interrupting execution",
                                task.taskId(), task.fencingToken(), task.timeoutSeconds());
                        executionThread.interrupt();
                    }
                }),
                timeoutMs,
                TimeUnit.MILLISECONDS
        );

        try {
            TaskResult result = handler.execute(context);
            heartbeatFuture.cancel(false);
            timeoutFuture.cancel(false);

            if (leaseLostOrCancelled.get()) {
                log.info("Skipping completion for task {} (token={}) because lease was lost or run cancelled",
                        task.taskId(), task.fencingToken());
                return;
            }
            if (timedOut.get()) {
                reportFailureSafely(
                        task,
                        workerId,
                        "Task execution exceeded step timeout of " + task.timeoutSeconds() + "s",
                        null,
                        true
                );
                return;
            }

            if (result != null && result.succeeded()) {
                reportSuccessSafely(task, workerId, result.outputPayloadJson());
            } else {
                String message = result != null ? result.errorMessage() : "Handler returned null TaskResult";
                boolean retryable = result == null || result.retryable();
                reportFailureSafely(task, workerId, message, null, retryable);
            }
        } catch (TaskExecutionException ex) {
            heartbeatFuture.cancel(false);
            timeoutFuture.cancel(false);
            if (leaseLostOrCancelled.get()) {
                log.info("Aborted execution of task {} (token={}) after lease loss or cancellation",
                        task.taskId(), task.fencingToken());
                return;
            }
            reportFailureSafely(task, workerId, ex.getMessage(), stackTraceToString(ex), ex.isRetryable());
        } catch (Exception ex) {
            heartbeatFuture.cancel(false);
            timeoutFuture.cancel(false);
            if (leaseLostOrCancelled.get()) {
                log.info("Aborted execution of task {} (token={}) after lease loss or cancellation",
                        task.taskId(), task.fencingToken());
                return;
            }
            if (timedOut.get()) {
                reportFailureSafely(
                        task,
                        workerId,
                        "Task execution exceeded step timeout of " + task.timeoutSeconds() + "s",
                        stackTraceToString(ex),
                        true
                );
                return;
            }
            reportFailureSafely(task, workerId, ex.getMessage(), stackTraceToString(ex), true);
        } finally {
            heartbeatFuture.cancel(false);
            timeoutFuture.cancel(false);
            Thread.interrupted();
        }
    }

    private static Map<String, String> buildTaskMdc(Map<String, String> previousMdc, UUID workerId, ClaimedTask task) {
        Map<String, String> context = previousMdc != null
                ? new java.util.HashMap<>(previousMdc)
                : new java.util.HashMap<>();
        context.put("sutra.workerId", workerId.toString());
        context.put("sutra.runId", task.runId().toString());
        context.put("sutra.taskId", task.taskId().toString());
        context.put("sutra.stepKey", task.stepKey());
        context.put("sutra.fencingToken", String.valueOf(task.fencingToken()));
        context.put("sutra.tenantId", task.tenantId());
        if (task.traceparent() != null && !task.traceparent().isBlank()) {
            context.put("traceparent", task.traceparent());
            String[] parts = task.traceparent().split("-");
            if (parts.length == 4 && parts[1].length() == 32) {
                context.put("traceId", parts[1]);
                context.put("spanId", parts[2]);
            }
        }
        return Map.copyOf(context);
    }

    private static void runWithMdc(Map<String, String> taskMdc, Runnable runnable) {
        Map<String, String> previous = MDC.getCopyOfContextMap();
        MDC.setContextMap(taskMdc);
        try {
            runnable.run();
        } finally {
            restoreMdc(previous);
        }
    }

    private static void restoreMdc(Map<String, String> previousMdc) {
        if (previousMdc == null || previousMdc.isEmpty()) {
            MDC.clear();
        } else {
            MDC.setContextMap(previousMdc);
        }
    }

    private void sendHeartbeat(
            UUID workerId,
            ClaimedTask task,
            AtomicBoolean leaseLostOrCancelled,
            Thread executionThread
    ) {
        try {
            HeartbeatResult result = taskDispatchService.renewLease(
                    task.taskId(),
                    workerId,
                    task.fencingToken(),
                    properties.getLeaseDuration()
            );
            if (!result.leaseRenewed() || result.cancelRequested()) {
                if (leaseLostOrCancelled.compareAndSet(false, true)) {
                    log.warn("Stopping task {} execution (token={}): leaseRenewed={}, cancelRequested={}, runStatus={}",
                            task.taskId(),
                            task.fencingToken(),
                            result.leaseRenewed(),
                            result.cancelRequested(),
                            result.runStatus());
                    executionThread.interrupt();
                }
            }
        } catch (Exception ex) {
            log.warn("Failed lease heartbeat for task {} (token={}): {}",
                    task.taskId(), task.fencingToken(), ex.getMessage());
        }
    }

    private void reportSuccessSafely(ClaimedTask task, UUID workerId, String outputPayloadJson) {
        try {
            taskDispatchService.completeTask(task.taskId(), workerId, task.fencingToken(), outputPayloadJson);
        } catch (StaleLeaseException ex) {
            log.warn("Discarded stale task completion for task {} (token={}): {}",
                    task.taskId(), task.fencingToken(), ex.getMessage());
        }
    }

    private void reportFailureSafely(
            ClaimedTask task,
            UUID workerId,
            String errorMessage,
            String stacktrace,
            boolean retryable
    ) {
        try {
            taskDispatchService.failTask(
                    task.taskId(),
                    workerId,
                    task.fencingToken(),
                    errorMessage,
                    stacktrace,
                    retryable
            );
        } catch (StaleLeaseException ex) {
            log.warn("Discarded stale task failure for task {} (token={}): {}",
                    task.taskId(), task.fencingToken(), ex.getMessage());
        }
    }

    private static String stackTraceToString(Throwable throwable) {
        StringWriter writer = new StringWriter();
        throwable.printStackTrace(new PrintWriter(writer));
        return writer.toString();
    }

    @Override
    public void destroy() {
        heartbeatScheduler.shutdownNow();
    }
}
