package com.sutra.core.taskengine.internal;

import com.sutra.contracts.dto.ClaimedTask;
import com.sutra.contracts.dto.HeartbeatResult;
import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import com.sutra.contracts.spi.StaleLeaseException;
import com.sutra.core.common.JsonbCodec;
import com.sutra.core.eventsaudit.ExecutionEventRecorder;
import com.sutra.core.eventsaudit.RecordExecutionEventCommand;
import com.sutra.core.taskengine.TaskDispatchService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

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

/**
 * Coordinates atomic task claiming, fenced lease renewal, completion fan-in, and retry/failure handling.
 */
@Service
public class TaskDispatchServiceImpl implements TaskDispatchService {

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

        TaskFailureTransitionSupport.executeWithDeadlockRetry(() -> transactionTemplate.executeWithoutResult(status -> {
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

        TaskFailureTransitionSupport.executeWithDeadlockRetry(() -> transactionTemplate.executeWithoutResult(status -> {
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
            TaskFailureTransitionSupport.transitionFailedOrExpiredTask(
                    dao,
                    snapshot,
                    runStatus,
                    normalizedError,
                    retryable,
                    "TASK_RETRY_SCHEDULED",
                    "TASK_FAILED",
                    eventTime,
                    events
            );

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
}
