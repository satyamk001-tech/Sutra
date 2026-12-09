package com.sutra.core.taskengine.internal;

import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.BackoffStrategy;
import com.sutra.contracts.model.RunStatus;
import com.sutra.core.eventsaudit.RecordExecutionEventCommand;
import org.springframework.dao.PessimisticLockingFailureException;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Shared transition helpers for bounded deadlock retries, backoff calculation, and failure cascades.
 */
final class TaskFailureTransitionSupport {

    private static final int MAX_DEADLOCK_RETRIES = 3;
    private static final long MAX_RETRY_BACKOFF_MS = Duration.ofHours(24).toMillis();

    private TaskFailureTransitionSupport() {
    }

    static void transitionFailedOrExpiredTask(
            JdbcTaskDispatchDao dao,
            JdbcTaskDispatchDao.FencedTaskSnapshot snapshot,
            RunStatus runStatus,
            String errorMessage,
            boolean retryable,
            String retryEventType,
            String terminalFailEventType,
            Instant eventTime,
            List<RecordExecutionEventCommand> events
    ) {
        boolean canRetry = retryable
                && snapshot.attemptCount() < snapshot.maxAttempts()
                && runStatus == RunStatus.RUNNING;

        if (canRetry) {
            long delayMs = computeRetryDelayMillis(
                    snapshot.backoffStrategy(),
                    snapshot.backoffSeconds(),
                    snapshot.backoffMultiplier(),
                    snapshot.attemptCount()
            );
            dao.scheduleTaskRetry(snapshot.taskId(), delayMs, errorMessage);

            Map<String, Object> retryPayload = new LinkedHashMap<>();
            retryPayload.put("stepKey", snapshot.stepKey());
            retryPayload.put("attemptNumber", snapshot.attemptCount());
            retryPayload.put("maxAttempts", snapshot.maxAttempts());
            retryPayload.put("retryDelayMs", delayMs);
            retryPayload.put("error", errorMessage);

            events.add(RecordExecutionEventCommand.recorded(
                    AggregateType.TASK,
                    snapshot.taskId(),
                    snapshot.runId(),
                    snapshot.taskId(),
                    retryEventType,
                    retryPayload,
                    eventTime
            ));
            return;
        }

        dao.markTaskTerminalFailed(snapshot.taskId(), errorMessage);

        Map<String, Object> failedPayload = new LinkedHashMap<>();
        failedPayload.put("stepKey", snapshot.stepKey());
        failedPayload.put("attemptNumber", snapshot.attemptCount());
        failedPayload.put("maxAttempts", snapshot.maxAttempts());
        failedPayload.put("retryable", retryable);
        failedPayload.put("error", errorMessage);

        events.add(RecordExecutionEventCommand.recorded(
                AggregateType.TASK,
                snapshot.taskId(),
                snapshot.runId(),
                snapshot.taskId(),
                terminalFailEventType,
                failedPayload,
                eventTime
        ));

        List<JdbcTaskDispatchDao.LockedChildTask> downstream =
                dao.lockEligibleDownstreamTasksForUpstreamFailure(snapshot.taskId());
        if (!downstream.isEmpty()) {
            List<UUID> downstreamIds = downstream.stream().map(JdbcTaskDispatchDao.LockedChildTask::id).toList();
            String cascadeReason = "Upstream task '" + snapshot.stepKey() + "' failed: " + errorMessage;
            dao.markTasksUpstreamFailed(downstreamIds, cascadeReason);

            for (JdbcTaskDispatchDao.LockedChildTask descendant : downstream) {
                Map<String, Object> upstreamFailedPayload = new LinkedHashMap<>();
                upstreamFailedPayload.put("stepKey", descendant.stepKey());
                upstreamFailedPayload.put("failedParentTaskId", snapshot.taskId().toString());
                upstreamFailedPayload.put("failedParentStepKey", snapshot.stepKey());

                events.add(RecordExecutionEventCommand.recorded(
                        AggregateType.TASK,
                        descendant.id(),
                        snapshot.runId(),
                        descendant.id(),
                        "TASK_UPSTREAM_FAILED",
                        upstreamFailedPayload,
                        eventTime
                ));
            }
        }

        long activeRemaining = dao.countActiveTasks(snapshot.runId());
        if (activeRemaining == 0L) {
            if (runStatus == RunStatus.CANCELLING) {
                dao.markRunCancelled(snapshot.runId());
                events.add(RecordExecutionEventCommand.recorded(
                        AggregateType.RUN,
                        snapshot.runId(),
                        snapshot.runId(),
                        null,
                        "RUN_CANCELLED",
                        Map.of("reason", "Run cancelled while draining task failure"),
                        eventTime
                ));
            } else if (runStatus == RunStatus.RUNNING) {
                String failureReason = "Task '" + snapshot.stepKey() + "' failed: " + errorMessage;
                dao.markRunFailed(snapshot.runId(), failureReason);
                events.add(RecordExecutionEventCommand.recorded(
                        AggregateType.RUN,
                        snapshot.runId(),
                        snapshot.runId(),
                        null,
                        "RUN_FAILED",
                        Map.of(
                                "failedTaskId", snapshot.taskId().toString(),
                                "failedStepKey", snapshot.stepKey(),
                                "failureReason", failureReason
                        ),
                        eventTime
                ));
            }
        }
    }

    static long computeRetryDelayMillis(
            BackoffStrategy strategy,
            int backoffSeconds,
            double backoffMultiplier,
            int attemptCount
    ) {
        double baseMillis = backoffSeconds * 1000.0;
        double rawMillis = switch (strategy) {
            case FIXED -> baseMillis;
            case EXPONENTIAL -> baseMillis * Math.pow(backoffMultiplier, Math.max(0, attemptCount - 1));
        };
        double cappedMillis = Math.min(rawMillis, (double) MAX_RETRY_BACKOFF_MS);
        double maxJitter = Math.min(cappedMillis * 0.1, MAX_RETRY_BACKOFF_MS - cappedMillis);
        double jitter = maxJitter > 0.0 ? ThreadLocalRandom.current().nextDouble(0.0, maxJitter) : 0.0;
        return Math.max(0L, Math.round(cappedMillis + jitter));
    }

    static void executeWithDeadlockRetry(Runnable action) {
        executeWithDeadlockRetry(() -> {
            action.run();
            return null;
        });
    }

    static <T> T executeWithDeadlockRetry(Supplier<T> action) {
        for (int attempt = 0; ; attempt++) {
            try {
                return action.get();
            } catch (RuntimeException ex) {
                if (attempt < MAX_DEADLOCK_RETRIES && isDeadlock(ex)) {
                    continue;
                }
                throw ex;
            }
        }
    }

    private static boolean isDeadlock(Throwable throwable) {
        if (throwable instanceof PessimisticLockingFailureException) {
            return true;
        }
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof SQLException sqlEx && "40P01".equals(sqlEx.getSQLState())) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }
}
