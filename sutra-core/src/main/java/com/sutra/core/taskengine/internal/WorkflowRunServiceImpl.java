package com.sutra.core.taskengine.internal;

import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import com.sutra.contracts.model.WorkflowStatus;
import com.sutra.core.eventsaudit.ExecutionEventRecorder;
import com.sutra.core.eventsaudit.RecordExecutionEventCommand;
import com.sutra.core.taskengine.InvalidRunStateException;
import com.sutra.core.taskengine.InvalidTaskStateException;
import com.sutra.core.taskengine.StartWorkflowRunCommand;
import com.sutra.core.taskengine.StartWorkflowRunResult;
import com.sutra.core.taskengine.TaskNotFoundException;
import com.sutra.core.taskengine.TaskView;
import com.sutra.core.taskengine.WorkflowNotActiveException;
import com.sutra.core.taskengine.WorkflowRunNotFoundException;
import com.sutra.core.taskengine.WorkflowRunService;
import com.sutra.core.taskengine.WorkflowRunView;
import com.sutra.core.workflow.WorkflowCatalogService;
import com.sutra.core.workflow.WorkflowDefinitionView;
import com.sutra.core.workflow.WorkflowEdgeView;
import com.sutra.core.workflow.WorkflowStepView;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Orchestrates transactional workflow run materialization, idempotent replay, manual retries, and cancellation.
 */
@Service
public class WorkflowRunServiceImpl implements WorkflowRunService {

    private final WorkflowCatalogService workflowCatalogService;
    private final JdbcWorkflowRunDao jdbcWorkflowRunDao;
    private final JdbcTaskDispatchDao jdbcTaskDispatchDao;
    private final ExecutionEventRecorder executionEventRecorder;
    private final TransactionTemplate transactionTemplate;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    public WorkflowRunServiceImpl(
            WorkflowCatalogService workflowCatalogService,
            JdbcWorkflowRunDao jdbcWorkflowRunDao,
            JdbcTaskDispatchDao jdbcTaskDispatchDao,
            ExecutionEventRecorder executionEventRecorder,
            TransactionTemplate transactionTemplate,
            JsonMapper jsonMapper,
            Clock clock
    ) {
        this.workflowCatalogService = Objects.requireNonNull(
                workflowCatalogService, "workflowCatalogService must not be null");
        this.jdbcWorkflowRunDao = Objects.requireNonNull(
                jdbcWorkflowRunDao, "jdbcWorkflowRunDao must not be null");
        this.jdbcTaskDispatchDao = Objects.requireNonNull(
                jdbcTaskDispatchDao, "jdbcTaskDispatchDao must not be null");
        this.executionEventRecorder = Objects.requireNonNull(
                executionEventRecorder, "executionEventRecorder must not be null");
        this.transactionTemplate = Objects.requireNonNull(
                transactionTemplate, "transactionTemplate must not be null");
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public StartWorkflowRunResult startRun(StartWorkflowRunCommand command) {
        Objects.requireNonNull(command, "command must not be null");

        WorkflowDefinitionView workflow = workflowCatalogService.getWorkflow(command.workflowId());
        if (workflow.status() != WorkflowStatus.ACTIVE) {
            throw new WorkflowNotActiveException(workflow.id(), workflow.status());
        }

        if (command.idempotencyKey() != null) {
            Optional<WorkflowRunView> existing = findIdempotentRun(workflow.id(), command.idempotencyKey());
            if (existing.isPresent()) {
                return new StartWorkflowRunResult(existing.get(), false);
            }
        }

        try {
            WorkflowRunView created = transactionTemplate.execute(
                    status -> materializeRunTransaction(workflow, command));
            if (created == null) {
                throw new IllegalStateException("Expected created WorkflowRunView for workflowId=" + workflow.id());
            }
            return new StartWorkflowRunResult(created, true);
        } catch (DataIntegrityViolationException ex) {
            if (command.idempotencyKey() != null) {
                Optional<WorkflowRunView> existing = findIdempotentRun(workflow.id(), command.idempotencyKey());
                if (existing.isPresent()) {
                    return new StartWorkflowRunResult(existing.get(), false);
                }
            }
            throw ex;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowRunView getRun(UUID runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        return jdbcWorkflowRunDao.findRunById(runId)
                .orElseThrow(() -> new WorkflowRunNotFoundException(runId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkflowRunView> listRecentRuns(int limit) {
        return listRecentRuns(limit, null, null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkflowRunView> listRecentRuns(int limit, RunStatus status, UUID workflowId) {
        int clampedLimit = Math.max(1, Math.min(limit, 100));
        return jdbcWorkflowRunDao.findRecentRuns(clampedLimit, status, workflowId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TaskView> listTasksForRun(UUID runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        if (jdbcWorkflowRunDao.findRunById(runId).isEmpty()) {
            throw new WorkflowRunNotFoundException(runId);
        }
        return jdbcWorkflowRunDao.findTasksByRunId(runId);
    }

    @Override
    public TaskView manualRetryTask(UUID taskId) {
        Objects.requireNonNull(taskId, "taskId must not be null");
        UUID runId = jdbcTaskDispatchDao.findRunIdByTaskId(taskId)
                .orElseThrow(() -> new TaskNotFoundException(taskId));

        return TaskFailureTransitionSupport.executeWithDeadlockRetry(
                () -> transactionTemplate.execute(status -> manualRetryInTransaction(runId, taskId)));
    }

    @Override
    public WorkflowRunView cancelRun(UUID runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        if (jdbcTaskDispatchDao.findRunStatus(runId).isEmpty()) {
            throw new WorkflowRunNotFoundException(runId);
        }

        return TaskFailureTransitionSupport.executeWithDeadlockRetry(
                () -> transactionTemplate.execute(status -> cancelRunInTransaction(runId)));
    }

    private TaskView manualRetryInTransaction(UUID runId, UUID taskId) {
        RunStatus runStatus = jdbcTaskDispatchDao.lockRunForUpdate(runId);
        if (runStatus == RunStatus.CANCELLING || runStatus == RunStatus.CANCELLED || runStatus == RunStatus.COMPLETED) {
            throw new InvalidRunStateException(
                    runId,
                    runStatus,
                    "Cannot manually retry task while run is in status " + runStatus
            );
        }

        List<JdbcTaskDispatchDao.LockedChildTask> lockedTasks = jdbcTaskDispatchDao.lockAllTasksForRunInOrder(runId);
        Map<UUID, JdbcTaskDispatchDao.LockedChildTask> tasksById = new LinkedHashMap<>();
        Map<UUID, TaskStatus> effectiveStatuses = new LinkedHashMap<>();
        for (JdbcTaskDispatchDao.LockedChildTask task : lockedTasks) {
            tasksById.put(task.id(), task);
            effectiveStatuses.put(task.id(), task.status());
        }

        JdbcTaskDispatchDao.LockedChildTask target = tasksById.get(taskId);
        if (target == null) {
            throw new TaskNotFoundException(taskId);
        }
        if (target.status() != TaskStatus.FAILED) {
            throw new InvalidTaskStateException(
                    taskId,
                    target.status(),
                    "Only terminal FAILED tasks can be manually retried, current status: " + target.status()
            );
        }

        jdbcTaskDispatchDao.resetFailedTaskForManualRetry(taskId);
        effectiveStatuses.put(taskId, TaskStatus.READY);

        List<JdbcTaskDispatchDao.TaskDependencyEdge> edges = jdbcTaskDispatchDao.findDependenciesForRun(runId);
        List<UUID> revertedDescendants = computeRevertibleDescendants(taskId, edges, effectiveStatuses);
        if (!revertedDescendants.isEmpty()) {
            jdbcTaskDispatchDao.revertTasksToPending(revertedDescendants);
        }

        Instant eventTime = clock.instant();
        List<RecordExecutionEventCommand> events = new ArrayList<>();
        if (runStatus == RunStatus.FAILED) {
            jdbcTaskDispatchDao.reopenFailedRun(runId);
            events.add(RecordExecutionEventCommand.recorded(
                    AggregateType.RUN,
                    runId,
                    runId,
                    null,
                    "RUN_REOPENED",
                    Map.of("reopenedByTaskId", taskId.toString()),
                    eventTime
            ));
        }

        events.add(RecordExecutionEventCommand.recorded(
                AggregateType.TASK,
                taskId,
                runId,
                taskId,
                "TASK_MANUAL_RETRY",
                Map.of("stepKey", target.stepKey(), "revertedDescendants", revertedDescendants.size()),
                eventTime
        ));

        for (UUID descendantId : revertedDescendants) {
            JdbcTaskDispatchDao.LockedChildTask descendant = tasksById.get(descendantId);
            events.add(RecordExecutionEventCommand.recorded(
                    AggregateType.TASK,
                    descendantId,
                    runId,
                    descendantId,
                    "TASK_REVERTED_TO_PENDING",
                    Map.of("stepKey", descendant.stepKey(), "retriedAncestorTaskId", taskId.toString()),
                    eventTime
            ));
        }
        executionEventRecorder.recordEvents(events);

        return jdbcWorkflowRunDao.findTaskById(taskId)
                .orElseThrow(() -> new TaskNotFoundException(taskId));
    }

    private WorkflowRunView cancelRunInTransaction(UUID runId) {
        RunStatus runStatus = jdbcTaskDispatchDao.lockRunForUpdate(runId);
        if (runStatus == RunStatus.COMPLETED || runStatus == RunStatus.FAILED) {
            throw new InvalidRunStateException(
                    runId,
                    runStatus,
                    "Cannot cancel workflow run in terminal status " + runStatus
            );
        }
        if (runStatus == RunStatus.CANCELLING || runStatus == RunStatus.CANCELLED) {
            return jdbcWorkflowRunDao.findRunById(runId)
                    .orElseThrow(() -> new WorkflowRunNotFoundException(runId));
        }

        List<JdbcTaskDispatchDao.LockedChildTask> lockedTasks = jdbcTaskDispatchDao.lockAllTasksForRunInOrder(runId);
        List<UUID> unclaimedTaskIds = new ArrayList<>();
        long runningCount = 0L;
        Instant eventTime = clock.instant();
        List<RecordExecutionEventCommand> events = new ArrayList<>();

        for (JdbcTaskDispatchDao.LockedChildTask task : lockedTasks) {
            if (task.status() == TaskStatus.PENDING
                    || task.status() == TaskStatus.READY
                    || task.status() == TaskStatus.RETRY_SCHEDULED) {
                unclaimedTaskIds.add(task.id());
                events.add(RecordExecutionEventCommand.recorded(
                        AggregateType.TASK,
                        task.id(),
                        runId,
                        task.id(),
                        "TASK_CANCELLED",
                        Map.of("stepKey", task.stepKey(), "previousStatus", task.status().name()),
                        eventTime
                ));
            } else if (task.status() == TaskStatus.RUNNING) {
                runningCount++;
            }
        }

        if (!unclaimedTaskIds.isEmpty()) {
            jdbcTaskDispatchDao.cancelUnclaimedTasks(unclaimedTaskIds);
        }

        if (runningCount > 0L) {
            jdbcTaskDispatchDao.markRunCancelling(runId);
            events.add(RecordExecutionEventCommand.recorded(
                    AggregateType.RUN,
                    runId,
                    runId,
                    null,
                    "RUN_CANCELLING",
                    Map.of("runningTasks", runningCount, "cancelledUnclaimedTasks", unclaimedTaskIds.size()),
                    eventTime
            ));
        } else {
            jdbcTaskDispatchDao.markRunCancelled(runId);
            events.add(RecordExecutionEventCommand.recorded(
                    AggregateType.RUN,
                    runId,
                    runId,
                    null,
                    "RUN_CANCELLED",
                    Map.of("cancelledUnclaimedTasks", unclaimedTaskIds.size()),
                    eventTime
            ));
        }

        executionEventRecorder.recordEvents(events);
        return jdbcWorkflowRunDao.findRunById(runId)
                .orElseThrow(() -> new WorkflowRunNotFoundException(runId));
    }

    private static List<UUID> computeRevertibleDescendants(
            UUID rootTaskId,
            List<JdbcTaskDispatchDao.TaskDependencyEdge> edges,
            Map<UUID, TaskStatus> effectiveStatuses
    ) {
        Map<UUID, List<UUID>> childrenByParent = new HashMap<>();
        Map<UUID, List<UUID>> parentsByChild = new HashMap<>();
        for (JdbcTaskDispatchDao.TaskDependencyEdge edge : edges) {
            childrenByParent.computeIfAbsent(edge.parentTaskId(), ignored -> new ArrayList<>())
                    .add(edge.childTaskId());
            parentsByChild.computeIfAbsent(edge.childTaskId(), ignored -> new ArrayList<>())
                    .add(edge.parentTaskId());
        }

        Set<UUID> reachable = new LinkedHashSet<>();
        Deque<UUID> queue = new ArrayDeque<>(childrenByParent.getOrDefault(rootTaskId, List.of()));
        while (!queue.isEmpty()) {
            UUID current = queue.removeFirst();
            if (reachable.add(current)) {
                for (UUID next : childrenByParent.getOrDefault(current, List.of())) {
                    if (!reachable.contains(next)) {
                        queue.addLast(next);
                    }
                }
            }
        }

        List<UUID> reverted = new ArrayList<>();
        boolean changed = true;
        while (changed) {
            changed = false;
            for (UUID candidate : reachable) {
                if (effectiveStatuses.get(candidate) != TaskStatus.UPSTREAM_FAILED) {
                    continue;
                }
                boolean hasFailedParent = parentsByChild.getOrDefault(candidate, List.of()).stream()
                        .map(effectiveStatuses::get)
                        .anyMatch(parentStatus -> parentStatus == TaskStatus.FAILED
                                || parentStatus == TaskStatus.UPSTREAM_FAILED
                                || parentStatus == TaskStatus.CANCELLED);
                if (!hasFailedParent) {
                    effectiveStatuses.put(candidate, TaskStatus.PENDING);
                    reverted.add(candidate);
                    changed = true;
                }
            }
        }
        return reverted;
    }

    private Optional<WorkflowRunView> findIdempotentRun(UUID workflowId, String idempotencyKey) {
        return transactionTemplate.execute(
                status -> jdbcWorkflowRunDao.findRunByWorkflowAndIdempotencyKey(workflowId, idempotencyKey));
    }

    private WorkflowRunView materializeRunTransaction(
            WorkflowDefinitionView workflow,
            StartWorkflowRunCommand command
    ) {
        Instant now = clock.instant();
        UUID runId = UUID.randomUUID();

        Map<UUID, Integer> incomingEdgeCounts = new HashMap<>();
        for (WorkflowStepView step : workflow.steps()) {
            incomingEdgeCounts.put(step.id(), 0);
        }
        for (WorkflowEdgeView edge : workflow.edges()) {
            incomingEdgeCounts.merge(edge.toStepId(), 1, Integer::sum);
        }

        Map<UUID, UUID> taskIdByStepId = new LinkedHashMap<>();
        List<JdbcWorkflowRunDao.TaskInsertRow> taskRows = new ArrayList<>(workflow.steps().size());
        List<TaskView> taskViews = new ArrayList<>(workflow.steps().size());
        List<RecordExecutionEventCommand> events = new ArrayList<>(workflow.steps().size() + 1);

        int readyCount = 0;
        for (WorkflowStepView step : workflow.steps()) {
            UUID taskId = UUID.randomUUID();
            taskIdByStepId.put(step.id(), taskId);

            int remainingDeps = incomingEdgeCounts.getOrDefault(step.id(), 0);
            TaskStatus initialStatus = remainingDeps == 0 ? TaskStatus.READY : TaskStatus.PENDING;
            Instant nextAttemptAt = initialStatus == TaskStatus.READY ? now : null;
            if (initialStatus == TaskStatus.READY) {
                readyCount++;
            }

            JsonNode taskInput = mergeTaskInput(step.defaultConfig(), command.inputPayload());

            taskRows.add(new JdbcWorkflowRunDao.TaskInsertRow(
                    taskId,
                    runId,
                    step.id(),
                    step.stepKey(),
                    step.taskType(),
                    initialStatus,
                    taskInput,
                    step.retryPolicy(),
                    remainingDeps,
                    nextAttemptAt,
                    now
            ));

            taskViews.add(new TaskView(
                    taskId,
                    runId,
                    step.id(),
                    step.stepKey(),
                    step.taskType(),
                    initialStatus,
                    taskInput,
                    null,
                    0,
                    step.retryPolicy(),
                    remainingDeps,
                    0L,
                    null,
                    null,
                    null,
                    nextAttemptAt,
                    null,
                    now,
                    null,
                    null,
                    now
            ));

            Map<String, Object> taskEventPayload = new LinkedHashMap<>();
            taskEventPayload.put("stepKey", step.stepKey());
            taskEventPayload.put("taskType", step.taskType());
            taskEventPayload.put("status", initialStatus.name());
            taskEventPayload.put("remainingDependencies", remainingDeps);

            events.add(RecordExecutionEventCommand.recorded(
                    AggregateType.TASK,
                    taskId,
                    runId,
                    taskId,
                    initialStatus == TaskStatus.READY ? "TASK_READY" : "TASK_CREATED",
                    taskEventPayload,
                    now
            ));
        }

        List<JdbcWorkflowRunDao.TaskDependencyInsertRow> depRows = new ArrayList<>(workflow.edges().size());
        for (WorkflowEdgeView edge : workflow.edges()) {
            UUID parentTaskId = taskIdByStepId.get(edge.fromStepId());
            UUID childTaskId = taskIdByStepId.get(edge.toStepId());
            depRows.add(new JdbcWorkflowRunDao.TaskDependencyInsertRow(runId, parentTaskId, childTaskId));
        }

        Map<String, Object> runEventPayload = new LinkedHashMap<>();
        runEventPayload.put("workflowId", workflow.id().toString());
        runEventPayload.put("workflowName", workflow.name());
        runEventPayload.put("workflowVersion", workflow.version());
        runEventPayload.put("triggerType", command.triggerType());
        runEventPayload.put("taskCount", taskRows.size());
        runEventPayload.put("readyTaskCount", readyCount);
        if (command.idempotencyKey() != null) {
            runEventPayload.put("idempotencyKey", command.idempotencyKey());
        }

        jdbcWorkflowRunDao.insertRun(
                runId,
                workflow.id(),
                RunStatus.RUNNING,
                command.triggerType(),
                command.idempotencyKey(),
                command.inputPayload(),
                now
        );
        jdbcWorkflowRunDao.insertTasks(taskRows);
        jdbcWorkflowRunDao.insertDependencies(depRows);

        executionEventRecorder.recordEvent(RecordExecutionEventCommand.recorded(
                AggregateType.RUN,
                runId,
                runId,
                null,
                "RUN_STARTED",
                runEventPayload,
                now
        ));
        executionEventRecorder.recordEvents(events);

        return new WorkflowRunView(
                runId,
                workflow.id(),
                RunStatus.RUNNING,
                command.triggerType(),
                command.idempotencyKey(),
                command.inputPayload(),
                null,
                null,
                0L,
                now,
                now,
                null,
                null,
                taskViews
        );
    }

    private ObjectNode mergeTaskInput(JsonNode stepDefaultConfig, JsonNode runInputPayload) {
        ObjectNode merged = jsonMapper.createObjectNode();
        if (stepDefaultConfig != null && stepDefaultConfig.isObject()) {
            stepDefaultConfig.properties().forEach(entry ->
                    merged.set(entry.getKey(), entry.getValue().deepCopy()));
        }
        if (runInputPayload != null && runInputPayload.isObject()) {
            runInputPayload.properties().forEach(entry ->
                    merged.set(entry.getKey(), entry.getValue().deepCopy()));
        }
        if (!merged.has("upstreamOutputs")) {
            merged.set("upstreamOutputs", jsonMapper.createObjectNode());
        }
        return merged;
    }
}
