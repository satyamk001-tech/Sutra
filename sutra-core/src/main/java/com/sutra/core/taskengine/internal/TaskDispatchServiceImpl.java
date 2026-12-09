package com.sutra.core.taskengine.internal;

import com.sutra.contracts.dto.ClaimedTask;
import com.sutra.contracts.dto.HeartbeatResult;
import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.BackoffStrategy;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import com.sutra.contracts.spi.StaleLeaseException;
import com.sutra.core.common.JsonbCodec;
import com.sutra.core.eventsaudit.ExecutionEventRecorder;
import com.sutra.core.eventsaudit.RecordExecutionEventCommand;
import com.sutra.core.taskengine.TaskDispatchService;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Coordinates atomic task claiming, fenced lease renewal, completion fan-in, and retry/failure handling.
 */
@Service
public class TaskDispatchServiceImpl implements TaskDispatchService {

    private static final int MAX_DEADLOCK_RETRIES = 3;
    private static final long MAX_RETRY_BACKOFF_MS = Duration.ofHours(24).toMillis();

    private final JdbcTaskDispatchDao dao;
    private final ExecutionEventRecorder executionEventRecorder;
    private final TransactionTemplate transactionTemplate;
    private final JsonbCodec jsonbCodec;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    public TaskDispatchServiceImpl(
            JdbcTaskDispatchDao dao,
            ExecutionEventRecorder executionEventRecorder,
            TransactionTemplate transactionTemplate,
            JsonbCodec jsonbCodec,
            JsonMapper jsonMapper,
            Clock clock
    ) {
        this.dao = Objects.requireNonNull(dao, "dao must not be null");
        this.executionEventRecorder = Objects.requireNonNull(
                executionEventRecorder, "executionEventRecorder must not be null");
        this.transactionTemplate = Objects.requireNonNull(
                transactionTemplate, "transactionTemplate must not be null");
        this.jsonbCodec = Objects.requireNonNull(jsonbCodec, "jsonbCodec must not be null");
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public Optional<ClaimedTask> claimNextTask(
            UUID workerId,
            List<String> supportedTaskTypes,
            Duration leaseDuration
    ) {
        Objects.requireNonNull(workerId, "workerId must not be null");
        Objects.requireNonNull(leaseDuration, "leaseDuration must not be null");
        if (leaseDuration.isZero() || leaseDuration.isNegative()) {
            throw new IllegalArgumentException("leaseDuration must be positive");
        }
        if (supportedTaskTypes == null || supportedTaskTypes.isEmpty()) {
            return Optional.empty();
        }

        return transactionTemplate.execute(status -> {
            Optional<ClaimedTask> claimedOpt = dao.claimNextTask(workerId, supportedTaskTypes, leaseDuration);
            if (claimedOpt.isEmpty()) {
                return Optional.empty();
            }

            ClaimedTask claimed = claimedOpt.get();
            dao.insertTaskAttempt(
                    UUID.randomUUID(),
                    claimed.taskId(),
                    claimed.runId(),
                    claimed.attemptNumber(),
                    claimed.fencingToken(),
                    workerId
            );

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("stepKey", claimed.stepKey());
            payload.put("taskType", claimed.taskType());
            payload.put("workerId", workerId.toString());
            payload.put("attemptNumber", claimed.attemptNumber());
            payload.put("fencingToken", claimed.fencingToken());
            payload.put("leaseExpiresAt", claimed.leaseExpiresAt().toString());

            executionEventRecorder.recordEvent(RecordExecutionEventCommand.recorded(
                    AggregateType.TASK,
                    claimed.taskId(),
                    claimed.runId(),
                    claimed.taskId(),
                    "TASK_CLAIMED",
                    payload,
                    clock.instant()
            ));
            return Optional.of(claimed);
        });
    }

    @Override
    public HeartbeatResult renewLease(UUID taskId, UUID workerId, long fencingToken, Duration leaseDuration) {
        Objects.requireNonNull(taskId, "taskId must not be null");
        Objects.requireNonNull(workerId, "workerId must not be null");
        Objects.requireNonNull(leaseDuration, "leaseDuration must not be null");
        if (leaseDuration.isZero() || leaseDuration.isNegative()) {
            throw new IllegalArgumentException("leaseDuration must be positive");
        }

        return transactionTemplate.execute(status -> {
            Optional<JdbcTaskDispatchDao.RenewedLeaseRow> renewed =
                    dao.renewFencedLease(taskId, workerId, fencingToken, leaseDuration);
            if (renewed.isPresent()) {
                JdbcTaskDispatchDao.RenewedLeaseRow row = renewed.get();
                RunStatus runStatus = dao.findRunStatus(row.runId()).orElse(RunStatus.RUNNING);
                return HeartbeatResult.renewed(runStatus, row.leaseExpiresAt());
            }

            RunStatus runStatus = dao.findRunStatusByTaskId(taskId).orElse(RunStatus.RUNNING);
            boolean cancelRequested = runStatus == RunStatus.CANCELLING || runStatus == RunStatus.CANCELLED;
            return HeartbeatResult.lost(cancelRequested, runStatus);
        });
    }

    @Override
    public void completeTask(UUID taskId, UUID workerId, long fencingToken, String outputPayloadJson) {
        Objects.requireNonNull(taskId, "taskId must not be null");
        Objects.requireNonNull(workerId, "workerId must not be null");
        JsonNode outputPayload = jsonbCodec.readTree(outputPayloadJson);

        executeWithDeadlockRetry(() -> transactionTemplate.executeWithoutResult(status -> {
            JdbcTaskDispatchDao.FencedTaskSnapshot completed = dao
                    .markTaskSucceededIfFenced(taskId, workerId, fencingToken, outputPayload)
                    .orElseThrow(() -> new StaleLeaseException(taskId, fencingToken));

            Long durationMs = completed.startedAt() != null
                    ? Math.max(0L, Duration.between(completed.startedAt(), completed.finishedAt()).toMillis())
                    : null;

            dao.finishAttemptSucceeded(taskId, fencingToken, completed.finishedAt(), durationMs, outputPayload);

            Instant eventTime = clock.instant();
            Map<String, Object> succeededPayload = new LinkedHashMap<>();
            succeededPayload.put("stepKey", completed.stepKey());
            succeededPayload.put("workerId", workerId.toString());
            succeededPayload.put("attemptNumber", completed.attemptCount());
            succeededPayload.put("fencingToken", fencingToken);
            if (durationMs != null) {
                succeededPayload.put("durationMs", durationMs);
            }

            List<RecordExecutionEventCommand> events = new ArrayList<>();
            events.add(RecordExecutionEventCommand.recorded(
                    AggregateType.TASK,
                    taskId,
                    completed.runId(),
                    taskId,
                    "TASK_SUCCEEDED",
                    succeededPayload,
                    eventTime
            ));

            List<UUID> satisfiedChildren = dao.markOutgoingDependenciesSatisfied(taskId);
            RunStatus runStatus = dao.lockRunForUpdate(completed.runId());

            if (!satisfiedChildren.isEmpty()) {
                List<JdbcTaskDispatchDao.LockedChildTask> lockedChildren = dao.lockTasksInOrder(satisfiedChildren);
                for (JdbcTaskDispatchDao.LockedChildTask child : lockedChildren) {
                    int remaining = Math.max(0, child.remainingDependencies() - 1);
                    if (remaining == 0
                            && child.status() == TaskStatus.PENDING
                            && runStatus == RunStatus.RUNNING) {
                        Map<String, JsonNode> parentOutputs = dao.loadSatisfiedParentOutputs(child.id());
                        JsonNode mergedInput = mergeUpstreamOutputs(child.inputPayload(), parentOutputs);
                        dao.unlockChildTaskReady(child.id(), mergedInput);

                        Map<String, Object> readyPayload = new LinkedHashMap<>();
                        readyPayload.put("stepKey", child.stepKey());
                        readyPayload.put("taskType", child.taskType());
                        readyPayload.put("unlockedByTaskId", taskId.toString());

                        events.add(RecordExecutionEventCommand.recorded(
                                AggregateType.TASK,
                                child.id(),
                                completed.runId(),
                                child.id(),
                                "TASK_READY",
                                readyPayload,
                                eventTime
                        ));
                    } else {
                        dao.updateChildRemainingDependencies(child.id(), remaining);
                    }
                }
            }

            rollupAfterTaskFinished(completed.runId(), runStatus, outputPayload, eventTime, events);
            executionEventRecorder.recordEvents(events);
        }));
    }

    @Override
    public void failTask(
            UUID taskId,
            UUID workerId,
            long fencingToken,
            String errorMessage,
            String errorStacktrace,
            boolean retryable
    ) {
        Objects.requireNonNull(taskId, "taskId must not be null");
        Objects.requireNonNull(workerId, "workerId must not be null");
        String normalizedError = (errorMessage == null || errorMessage.isBlank())
                ? "Task execution failed"
                : errorMessage;

        executeWithDeadlockRetry(() -> transactionTemplate.executeWithoutResult(status -> {
            JdbcTaskDispatchDao.FencedTaskSnapshot snapshot = dao
                    .lockFencedRunningTask(taskId, workerId, fencingToken)
                    .orElseThrow(() -> new StaleLeaseException(taskId, fencingToken));

            RunStatus runStatus = dao.lockRunForUpdate(snapshot.runId());
            Long durationMs = snapshot.startedAt() != null
                    ? Math.max(0L, Duration.between(snapshot.startedAt(), snapshot.finishedAt()).toMillis())
                    : null;

            dao.finishAttemptFailed(
                    taskId,
                    fencingToken,
                    snapshot.finishedAt(),
                    durationMs,
                    normalizedError,
                    errorStacktrace
            );

            Instant eventTime = clock.instant();
            List<RecordExecutionEventCommand> events = new ArrayList<>();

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
                dao.scheduleTaskRetry(taskId, delayMs, normalizedError);

                Map<String, Object> retryPayload = new LinkedHashMap<>();
                retryPayload.put("stepKey", snapshot.stepKey());
                retryPayload.put("attemptNumber", snapshot.attemptCount());
                retryPayload.put("maxAttempts", snapshot.maxAttempts());
                retryPayload.put("retryDelayMs", delayMs);
                retryPayload.put("error", normalizedError);

                events.add(RecordExecutionEventCommand.recorded(
                        AggregateType.TASK,
                        taskId,
                        snapshot.runId(),
                        taskId,
                        "TASK_RETRY_SCHEDULED",
                        retryPayload,
                        eventTime
                ));
            } else {
                dao.markTaskTerminalFailed(taskId, normalizedError);

                Map<String, Object> failedPayload = new LinkedHashMap<>();
                failedPayload.put("stepKey", snapshot.stepKey());
                failedPayload.put("attemptNumber", snapshot.attemptCount());
                failedPayload.put("maxAttempts", snapshot.maxAttempts());
                failedPayload.put("retryable", retryable);
                failedPayload.put("error", normalizedError);

                events.add(RecordExecutionEventCommand.recorded(
                        AggregateType.TASK,
                        taskId,
                        snapshot.runId(),
                        taskId,
                        "TASK_FAILED",
                        failedPayload,
                        eventTime
                ));

                List<JdbcTaskDispatchDao.LockedChildTask> downstream =
                        dao.lockEligibleDownstreamTasksForUpstreamFailure(taskId);
                if (!downstream.isEmpty()) {
                    List<UUID> downstreamIds = downstream.stream().map(JdbcTaskDispatchDao.LockedChildTask::id).toList();
                    String cascadeReason = "Upstream task '" + snapshot.stepKey() + "' failed: " + normalizedError;
                    dao.markTasksUpstreamFailed(downstreamIds, cascadeReason);

                    for (JdbcTaskDispatchDao.LockedChildTask descendant : downstream) {
                        Map<String, Object> upstreamFailedPayload = new LinkedHashMap<>();
                        upstreamFailedPayload.put("stepKey", descendant.stepKey());
                        upstreamFailedPayload.put("failedParentTaskId", taskId.toString());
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
                        String failureReason = "Task '" + snapshot.stepKey() + "' failed: " + normalizedError;
                        dao.markRunFailed(snapshot.runId(), failureReason);
                        events.add(RecordExecutionEventCommand.recorded(
                                AggregateType.RUN,
                                snapshot.runId(),
                                snapshot.runId(),
                                null,
                                "RUN_FAILED",
                                Map.of(
                                        "failedTaskId", taskId.toString(),
                                        "failedStepKey", snapshot.stepKey(),
                                        "failureReason", failureReason
                                ),
                                eventTime
                        ));
                    }
                }
            }

            executionEventRecorder.recordEvents(events);
        }));
    }

    private void rollupAfterTaskFinished(
            UUID runId,
            RunStatus runStatus,
            JsonNode lastTaskOutput,
            Instant eventTime,
            List<RecordExecutionEventCommand> events
    ) {
        if (runStatus == RunStatus.RUNNING) {
            long nonSucceededCount = dao.countNonSucceededOrCancelledTasks(runId);
            if (nonSucceededCount == 0L) {
                dao.markRunCompleted(runId, lastTaskOutput);
                events.add(RecordExecutionEventCommand.recorded(
                        AggregateType.RUN,
                        runId,
                        runId,
                        null,
                        "RUN_COMPLETED",
                        Map.of("status", RunStatus.COMPLETED.name()),
                        eventTime
                ));
                return;
            }
            long activeCount = dao.countActiveTasks(runId);
            if (activeCount == 0L) {
                dao.markRunFailed(runId, "Workflow run finished with failed or blocked tasks");
                events.add(RecordExecutionEventCommand.recorded(
                        AggregateType.RUN,
                        runId,
                        runId,
                        null,
                        "RUN_FAILED",
                        Map.of("failureReason", "Workflow run finished with failed or blocked tasks"),
                        eventTime
                ));
            }
        } else if (runStatus == RunStatus.CANCELLING) {
            long activeCount = dao.countActiveTasks(runId);
            if (activeCount == 0L) {
                dao.markRunCancelled(runId);
                events.add(RecordExecutionEventCommand.recorded(
                        AggregateType.RUN,
                        runId,
                        runId,
                        null,
                        "RUN_CANCELLED",
                        Map.of("status", RunStatus.CANCELLED.name()),
                        eventTime
                ));
            }
        }
    }

    private JsonNode mergeUpstreamOutputs(JsonNode existingInput, Map<String, JsonNode> parentOutputs) {
        ObjectNode root = (existingInput instanceof ObjectNode obj)
                ? obj.deepCopy()
                : jsonMapper.createObjectNode();
        ObjectNode upstreamNode = root.has("upstreamOutputs") && root.get("upstreamOutputs").isObject()
                ? (ObjectNode) root.get("upstreamOutputs")
                : root.putObject("upstreamOutputs");

        parentOutputs.forEach((stepKey, output) ->
                upstreamNode.set(stepKey, output != null ? output.deepCopy() : jsonMapper.createObjectNode()));
        return root;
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

    private static void executeWithDeadlockRetry(Runnable action) {
        executeWithDeadlockRetry(() -> {
            action.run();
            return null;
        });
    }

    private static <T> T executeWithDeadlockRetry(Supplier<T> action) {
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
