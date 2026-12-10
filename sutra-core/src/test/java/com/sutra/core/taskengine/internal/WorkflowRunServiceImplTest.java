package com.sutra.core.taskengine.internal;

import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.RetryPolicy;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import com.sutra.contracts.model.WorkflowStatus;
import com.sutra.core.eventsaudit.ExecutionEventRecorder;
import com.sutra.core.eventsaudit.RecordExecutionEventCommand;
import com.sutra.core.taskengine.InvalidRunStateException;
import com.sutra.core.taskengine.InvalidTaskStateException;
import com.sutra.core.taskengine.StartWorkflowRunCommand;
import com.sutra.core.taskengine.StartWorkflowRunResult;
import com.sutra.core.taskengine.TaskView;
import com.sutra.core.taskengine.WorkflowNotActiveException;
import com.sutra.core.taskengine.WorkflowRunNotFoundException;
import com.sutra.core.taskengine.WorkflowRunView;
import com.sutra.core.workflow.RegisterWorkflowCommand;
import com.sutra.core.workflow.WorkflowCatalogService;
import com.sutra.core.workflow.WorkflowDefinitionView;
import com.sutra.core.workflow.WorkflowEdgeView;
import com.sutra.core.workflow.WorkflowStepView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkflowRunServiceImplTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-09T07:00:00Z");

    private static final PlatformTransactionManager NO_OP_TX_MANAGER = new AbstractPlatformTransactionManager() {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    };

    @Mock
    private WorkflowCatalogService workflowCatalogService;

    @Mock
    private JdbcWorkflowRunDao jdbcWorkflowRunDao;

    @Mock
    private JdbcTaskDispatchDao jdbcTaskDispatchDao;

    @Mock
    private ExecutionEventRecorder executionEventRecorder;

    private JsonMapper jsonMapper;
    private WorkflowRunServiceImpl service;

    @BeforeEach
    void setUp() {
        jsonMapper = JsonMapper.builder().build();
        service = new WorkflowRunServiceImpl(
                workflowCatalogService,
                jdbcWorkflowRunDao,
                jdbcTaskDispatchDao,
                executionEventRecorder,
                new TransactionTemplate(NO_OP_TX_MANAGER),
                jsonMapper,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void materializesDiamondDagIntoReadyAndPendingTasksDependenciesAndAuditEvents() {
        UUID workflowId = UUID.randomUUID();
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID s3 = UUID.randomUUID();
        UUID s4 = UUID.randomUUID();

        WorkflowDefinitionView diamondWorkflow = new WorkflowDefinitionView(
                workflowId,
                "order-workflow",
                1,
                "Diamond order flow",
                WorkflowStatus.ACTIVE,
                FIXED_NOW,
                FIXED_NOW,
                List.of(
                        step(s1, "validate-payment", "payment.validate",
                                jsonMapper.createObjectNode().put("gateway", "stripe")),
                        step(s2, "reserve-inventory", "inventory.reserve", jsonMapper.createObjectNode()),
                        step(s3, "fraud-check", "fraud.check", jsonMapper.createObjectNode()),
                        step(s4, "arrange-shipment", "shipping.arrange", jsonMapper.createObjectNode())
                ),
                List.of(
                        edge(s1, "validate-payment", s2, "reserve-inventory"),
                        edge(s1, "validate-payment", s3, "fraud-check"),
                        edge(s2, "reserve-inventory", s4, "arrange-shipment"),
                        edge(s3, "fraud-check", s4, "arrange-shipment")
                )
        );

        when(workflowCatalogService.getWorkflow(workflowId)).thenReturn(diamondWorkflow);

        ObjectNode runInput = jsonMapper.createObjectNode().put("orderId", "ord-101").put("amount", 4999);
        StartWorkflowRunResult result = service.startRun(
                new StartWorkflowRunCommand(workflowId, null, "req-101", runInput)
        );

        assertThat(result.created()).isTrue();
        WorkflowRunView run = result.run();
        assertThat(run.status()).isEqualTo(RunStatus.RUNNING);
        assertThat(run.triggerType()).isEqualTo("API");
        assertThat(run.idempotencyKey()).isEqualTo("req-101");
        assertThat(run.tasks()).hasSize(4);

        TaskView root = taskByKey(run.tasks(), "validate-payment");
        assertThat(root.status()).isEqualTo(TaskStatus.READY);
        assertThat(root.remainingDependencies()).isZero();
        assertThat(root.nextAttemptAt()).isEqualTo(FIXED_NOW);
        assertThat(root.inputPayload().path("gateway").asString()).isEqualTo("stripe");
        assertThat(root.inputPayload().path("orderId").asString()).isEqualTo("ord-101");
        assertThat(root.inputPayload().path("upstreamOutputs").isObject()).isTrue();

        TaskView inv = taskByKey(run.tasks(), "reserve-inventory");
        TaskView fraud = taskByKey(run.tasks(), "fraud-check");
        TaskView ship = taskByKey(run.tasks(), "arrange-shipment");
        assertThat(inv.status()).isEqualTo(TaskStatus.PENDING);
        assertThat(inv.remainingDependencies()).isEqualTo(1);
        assertThat(inv.nextAttemptAt()).isNull();
        assertThat(fraud.status()).isEqualTo(TaskStatus.PENDING);
        assertThat(fraud.remainingDependencies()).isEqualTo(1);
        assertThat(ship.status()).isEqualTo(TaskStatus.PENDING);
        assertThat(ship.remainingDependencies()).isEqualTo(2);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<JdbcWorkflowRunDao.TaskDependencyInsertRow>> depsCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(jdbcWorkflowRunDao).insertDependencies(depsCaptor.capture());
        assertThat(depsCaptor.getValue()).hasSize(4);

        ArgumentCaptor<RecordExecutionEventCommand> runEventCaptor =
                ArgumentCaptor.forClass(RecordExecutionEventCommand.class);
        verify(executionEventRecorder).recordEvent(runEventCaptor.capture());
        assertThat(runEventCaptor.getValue().aggregateType()).isEqualTo(AggregateType.RUN);
        assertThat(runEventCaptor.getValue().eventType()).isEqualTo("RUN_STARTED");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RecordExecutionEventCommand>> taskEventsCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(executionEventRecorder).recordEvents(taskEventsCaptor.capture());
        assertThat(taskEventsCaptor.getValue()).hasSize(4);
        assertThat(taskEventsCaptor.getValue())
                .extracting(RecordExecutionEventCommand::eventType)
                .containsExactly("TASK_READY", "TASK_CREATED", "TASK_CREATED", "TASK_CREATED");
    }

    @Test
    void returnsExistingRunWithoutInsertingWhenIdempotencyKeyAlreadyExists() {
        UUID workflowId = UUID.randomUUID();
        UUID existingRunId = UUID.randomUUID();
        WorkflowDefinitionView workflow = singleStepWorkflow(workflowId, WorkflowStatus.ACTIVE);
        WorkflowRunView existingRun = new WorkflowRunView(
                existingRunId,
                workflowId,
                RunStatus.RUNNING,
                "API",
                "idem-abc",
                jsonMapper.createObjectNode(),
                null,
                null,
                0L,
                FIXED_NOW,
                FIXED_NOW,
                null,
                null,
                List.of()
        );

        when(workflowCatalogService.getWorkflow(workflowId)).thenReturn(workflow);
        when(jdbcWorkflowRunDao.findRunByWorkflowAndIdempotencyKey("default", workflowId, "idem-abc"))
                .thenReturn(Optional.of(existingRun));

        StartWorkflowRunResult result = service.startRun(
                new StartWorkflowRunCommand(workflowId, "API", "idem-abc", null)
        );

        assertThat(result.created()).isFalse();
        assertThat(result.run().id()).isEqualTo(existingRunId);
        verify(jdbcWorkflowRunDao, never()).insertRun(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void recoversCanonicalRunWhenConcurrentInsertHitsUniqueIdempotencyConstraint() {
        UUID workflowId = UUID.randomUUID();
        UUID canonicalRunId = UUID.randomUUID();
        WorkflowDefinitionView workflow = singleStepWorkflow(workflowId, WorkflowStatus.ACTIVE);
        WorkflowRunView canonicalRun = new WorkflowRunView(
                canonicalRunId,
                workflowId,
                RunStatus.RUNNING,
                "API",
                "race-key",
                jsonMapper.createObjectNode(),
                null,
                null,
                0L,
                FIXED_NOW,
                FIXED_NOW,
                null,
                null,
                List.of()
        );

        when(workflowCatalogService.getWorkflow(workflowId)).thenReturn(workflow);
        when(jdbcWorkflowRunDao.findRunByWorkflowAndIdempotencyKey("default", workflowId, "race-key"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(canonicalRun));
        doThrow(new DataIntegrityViolationException("uq_workflow_runs_idempotency"))
                .when(jdbcWorkflowRunDao)
                .insertRun(any(), eq(workflowId), any(), any(), eq("race-key"), any(), any());

        StartWorkflowRunResult result = service.startRun(
                new StartWorkflowRunCommand(workflowId, "API", "race-key", null)
        );

        assertThat(result.created()).isFalse();
        assertThat(result.run().id()).isEqualTo(canonicalRunId);
    }

    @Test
    void rejectsNonActiveWorkflow() {
        UUID workflowId = UUID.randomUUID();
        when(workflowCatalogService.getWorkflow(workflowId))
                .thenReturn(singleStepWorkflow(workflowId, WorkflowStatus.ARCHIVED));

        assertThatThrownBy(() -> service.startRun(
                new StartWorkflowRunCommand(workflowId, "API", null, null)))
                .isInstanceOf(WorkflowNotActiveException.class)
                .hasMessageContaining("ARCHIVED");
    }

    @Test
    void getRunThrowsNotFoundWhenMissing() {
        UUID missingRunId = UUID.randomUUID();
        when(jdbcWorkflowRunDao.findRunById(missingRunId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getRun(missingRunId))
                .isInstanceOf(WorkflowRunNotFoundException.class);
    }

    @Test
    void manualRetryResetsFailedTaskRevertsEligibleDescendantsAndReopensFailedRun() {
        UUID runId = UUID.randomUUID();
        UUID failedTaskId = UUID.randomUUID();
        UUID okSiblingId = UUID.randomUUID();
        UUID downstreamId = UUID.randomUUID();

        when(jdbcTaskDispatchDao.findRunIdByTaskId(failedTaskId)).thenReturn(Optional.of(runId));
        when(jdbcTaskDispatchDao.lockRunForUpdate(runId)).thenReturn(RunStatus.FAILED);
        when(jdbcTaskDispatchDao.lockAllTasksForRunInOrder(runId)).thenReturn(List.of(
                new JdbcTaskDispatchDao.LockedChildTask(
                        failedTaskId, "reserve-inventory", "inventory.reserve",
                        TaskStatus.FAILED, jsonMapper.createObjectNode(), 0),
                new JdbcTaskDispatchDao.LockedChildTask(
                        okSiblingId, "fraud-check", "fraud.check",
                        TaskStatus.SUCCEEDED, jsonMapper.createObjectNode(), 0),
                new JdbcTaskDispatchDao.LockedChildTask(
                        downstreamId, "arrange-shipment", "shipping.arrange",
                        TaskStatus.UPSTREAM_FAILED, jsonMapper.createObjectNode(), 1)
        ));
        when(jdbcTaskDispatchDao.findDependenciesForRun(runId)).thenReturn(List.of(
                new JdbcTaskDispatchDao.TaskDependencyEdge(failedTaskId, downstreamId),
                new JdbcTaskDispatchDao.TaskDependencyEdge(okSiblingId, downstreamId)
        ));
        TaskView resetView = new TaskView(
                failedTaskId, runId, UUID.randomUUID(), "reserve-inventory", "inventory.reserve",
                TaskStatus.READY, jsonMapper.createObjectNode(), null, 3, RetryPolicy.defaults(),
                0, 3L, null, null, null, FIXED_NOW, null, FIXED_NOW, null, null, FIXED_NOW
        );
        when(jdbcWorkflowRunDao.findTaskById(failedTaskId)).thenReturn(Optional.of(resetView));

        TaskView result = service.manualRetryTask(failedTaskId);

        assertThat(result.status()).isEqualTo(TaskStatus.READY);
        verify(jdbcTaskDispatchDao).resetFailedTaskForManualRetry(failedTaskId);
        verify(jdbcTaskDispatchDao).revertTasksToPending(List.of(downstreamId));
        verify(jdbcTaskDispatchDao).reopenFailedRun(runId);
    }

    @Test
    void manualRetryRejectsNonFailedTask() {
        UUID runId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();

        when(jdbcTaskDispatchDao.findRunIdByTaskId(taskId)).thenReturn(Optional.of(runId));
        when(jdbcTaskDispatchDao.lockRunForUpdate(runId)).thenReturn(RunStatus.RUNNING);
        when(jdbcTaskDispatchDao.lockAllTasksForRunInOrder(runId)).thenReturn(List.of(
                new JdbcTaskDispatchDao.LockedChildTask(
                        taskId, "step-1", "task.one", TaskStatus.SUCCEEDED, jsonMapper.createObjectNode(), 0)
        ));

        assertThatThrownBy(() -> service.manualRetryTask(taskId))
                .isInstanceOf(InvalidTaskStateException.class);
    }

    @Test
    void cancelRunTransitionsToCancellingWhenRunningTasksExistAndCancelledOtherwise() {
        UUID runWithRunning = UUID.randomUUID();
        UUID pendingId = UUID.randomUUID();
        UUID runningId = UUID.randomUUID();

        when(jdbcTaskDispatchDao.findRunStatus(runWithRunning)).thenReturn(Optional.of(RunStatus.RUNNING));
        when(jdbcTaskDispatchDao.lockRunForUpdate(runWithRunning)).thenReturn(RunStatus.RUNNING);
        when(jdbcTaskDispatchDao.lockAllTasksForRunInOrder(runWithRunning)).thenReturn(List.of(
                new JdbcTaskDispatchDao.LockedChildTask(
                        pendingId, "step-2", "task.two", TaskStatus.PENDING, jsonMapper.createObjectNode(), 1),
                new JdbcTaskDispatchDao.LockedChildTask(
                        runningId, "step-1", "task.one", TaskStatus.RUNNING, jsonMapper.createObjectNode(), 0)
        ));
        WorkflowRunView cancellingView = new WorkflowRunView(
                runWithRunning, UUID.randomUUID(), RunStatus.CANCELLING, "API", null,
                jsonMapper.createObjectNode(), null, null, 1L, FIXED_NOW, FIXED_NOW, null, null, List.of()
        );
        when(jdbcWorkflowRunDao.findRunById(runWithRunning)).thenReturn(Optional.of(cancellingView));

        WorkflowRunView cancelling = service.cancelRun(runWithRunning);
        assertThat(cancelling.status()).isEqualTo(RunStatus.CANCELLING);
        verify(jdbcTaskDispatchDao).cancelUnclaimedTasks(List.of(pendingId));
        verify(jdbcTaskDispatchDao).markRunCancelling(runWithRunning);

        UUID terminalRunId = UUID.randomUUID();
        when(jdbcTaskDispatchDao.findRunStatus(terminalRunId)).thenReturn(Optional.of(RunStatus.COMPLETED));
        when(jdbcTaskDispatchDao.lockRunForUpdate(terminalRunId)).thenReturn(RunStatus.COMPLETED);
        assertThatThrownBy(() -> service.cancelRun(terminalRunId))
                .isInstanceOf(InvalidRunStateException.class);
    }

    @Test
    void clampsLimitAndForwardsStatusAndWorkflowIdFiltersToDao() {
        UUID workflowId = UUID.randomUUID();
        when(jdbcWorkflowRunDao.findRecentRuns(100, RunStatus.FAILED, workflowId, null)).thenReturn(List.of());
        when(jdbcWorkflowRunDao.findRecentRuns(1, null, null, null)).thenReturn(List.of());

        service.listRecentRuns(500, RunStatus.FAILED, workflowId);
        service.listRecentRuns(0);

        verify(jdbcWorkflowRunDao).findRecentRuns(100, RunStatus.FAILED, workflowId, null);
        verify(jdbcWorkflowRunDao).findRecentRuns(1, null, null, null);
    }

    @Test
    void compensatesFailedRunBySchedulingReverseOrderSagaSteps() {
        UUID origWorkflowId = UUID.randomUUID();
        UUID origRunId = UUID.randomUUID();
        UUID step1Id = UUID.randomUUID();
        UUID step2Id = UUID.randomUUID();
        UUID compWorkflowId = UUID.randomUUID();

        WorkflowStepView s1 = new WorkflowStepView(
                step1Id, "debit", "Debit Card", "payment.debit",
                jsonMapper.createObjectNode(), RetryPolicy.defaults(), FIXED_NOW, "payment.refund");
        WorkflowStepView s2 = new WorkflowStepView(
                step2Id, "reserve", "Reserve Stock", "inventory.reserve",
                jsonMapper.createObjectNode(), RetryPolicy.defaults(), FIXED_NOW, "inventory.release");

        WorkflowDefinitionView origWf = new WorkflowDefinitionView(
                origWorkflowId, "checkout", 1, null, WorkflowStatus.ACTIVE,
                FIXED_NOW, FIXED_NOW, List.of(s1, s2), List.of()
        );
        TaskView t1 = new TaskView(
                UUID.randomUUID(), origRunId, step1Id, "debit", "payment.debit", TaskStatus.SUCCEEDED,
                jsonMapper.createObjectNode(), jsonMapper.createObjectNode().put("txId", "tx-1"),
                1, RetryPolicy.defaults(), 0, 1L, null, null, null, FIXED_NOW, null,
                FIXED_NOW, FIXED_NOW.minusSeconds(10), FIXED_NOW.minusSeconds(5), FIXED_NOW
        );
        TaskView t2 = new TaskView(
                UUID.randomUUID(), origRunId, step2Id, "reserve", "inventory.reserve", TaskStatus.SUCCEEDED,
                jsonMapper.createObjectNode(), jsonMapper.createObjectNode().put("resId", "r-2"),
                1, RetryPolicy.defaults(), 0, 1L, null, null, null, FIXED_NOW, null,
                FIXED_NOW, FIXED_NOW.minusSeconds(4), FIXED_NOW.minusSeconds(1), FIXED_NOW
        );
        WorkflowRunView failedRun = new WorkflowRunView(
                origRunId, origWorkflowId, RunStatus.FAILED, "API", null,
                jsonMapper.createObjectNode().put("orderId", "ord-9"), null, "ship failed", 2L,
                FIXED_NOW, FIXED_NOW, null, null, List.of(t1, t2)
        );

        when(jdbcWorkflowRunDao.findRunByTriggerAndIdempotencyKey("COMPENSATION", "compensate:" + origRunId))
                .thenReturn(Optional.empty());
        when(jdbcWorkflowRunDao.findRunById(origRunId)).thenReturn(Optional.of(failedRun));
        when(workflowCatalogService.getWorkflow(origWorkflowId)).thenReturn(origWf);
        when(workflowCatalogService.registerWorkflow(any(RegisterWorkflowCommand.class)))
                .thenAnswer(inv -> {
                    RegisterWorkflowCommand cmd = inv.getArgument(0);
                    assertThat(cmd.steps()).extracting("stepKey", "taskType")
                            .containsExactly(
                                    org.assertj.core.groups.Tuple.tuple("compensate-reserve", "inventory.release"),
                                    org.assertj.core.groups.Tuple.tuple("compensate-debit", "payment.refund")
                            );
                    assertThat(cmd.edges()).hasSize(1);
                    UUID c1 = UUID.randomUUID();
                    UUID c2 = UUID.randomUUID();
                    WorkflowDefinitionView created = new WorkflowDefinitionView(
                            compWorkflowId, cmd.name(), 1, cmd.description(), WorkflowStatus.ACTIVE,
                            FIXED_NOW, FIXED_NOW,
                            List.of(
                                    new WorkflowStepView(c1, "compensate-reserve", "Compensate Reserve Stock",
                                            "inventory.release", cmd.steps().get(0).defaultConfig(),
                                            RetryPolicy.defaults(), FIXED_NOW),
                                    new WorkflowStepView(c2, "compensate-debit", "Compensate Debit Card",
                                            "payment.refund", cmd.steps().get(1).defaultConfig(),
                                            RetryPolicy.defaults(), FIXED_NOW)
                            ),
                            List.of(new WorkflowEdgeView(UUID.randomUUID(), c1, "compensate-reserve",
                                    c2, "compensate-debit", FIXED_NOW))
                    );
                    when(workflowCatalogService.getWorkflow(compWorkflowId)).thenReturn(created);
                    return created;
                });

        StartWorkflowRunResult result = service.compensateRun(origRunId);

        assertThat(result.created()).isTrue();
        assertThat(result.run().triggerType()).isEqualTo("COMPENSATION");
        assertThat(result.run().idempotencyKey()).isEqualTo("compensate:" + origRunId);
        assertThat(result.run().tasks()).hasSize(2);
    }

    @Test
    void rejectsCrossTenantAccessAndMutationsForDifferentTenant() {
        UUID runId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        WorkflowRunView tenantARun = new WorkflowRunView(
                runId, UUID.randomUUID(), RunStatus.FAILED, "API", null,
                jsonMapper.createObjectNode(), null, "boom", 1L,
                FIXED_NOW, FIXED_NOW, null, null, List.of(), "tenant-a", null
        );
        when(jdbcWorkflowRunDao.findRunById(runId)).thenReturn(Optional.of(tenantARun));
        when(jdbcTaskDispatchDao.findRunIdByTaskId(taskId)).thenReturn(Optional.of(runId));

        assertThat(service.getRunForTenant(runId, "tenant-a").id()).isEqualTo(runId);
        assertThatThrownBy(() -> service.getRunForTenant(runId, "tenant-b"))
                .isInstanceOf(WorkflowRunNotFoundException.class);
        assertThatThrownBy(() -> service.cancelRunForTenant(runId, "tenant-b"))
                .isInstanceOf(WorkflowRunNotFoundException.class);
        assertThatThrownBy(() -> service.manualRetryTaskForTenant(taskId, "tenant-b"))
                .isInstanceOf(com.sutra.core.taskengine.TaskNotFoundException.class);
        verify(jdbcTaskDispatchDao, never()).resetFailedTaskForManualRetry(taskId);
    }

    @Test
    void scopesIdempotencyLookupByTenantId() {
        UUID workflowId = UUID.randomUUID();
        WorkflowDefinitionView workflow = singleStepWorkflow(workflowId, WorkflowStatus.ACTIVE);
        when(workflowCatalogService.getWorkflow(workflowId)).thenReturn(workflow);
        when(jdbcWorkflowRunDao.findRunByWorkflowAndIdempotencyKey("tenant-b", workflowId, "shared-key"))
                .thenReturn(Optional.empty());

        StartWorkflowRunResult result = service.startRun(new StartWorkflowRunCommand(
                workflowId, "API", "shared-key", jsonMapper.createObjectNode(), "tenant-b", null));

        assertThat(result.created()).isTrue();
        assertThat(result.run().tenantId()).isEqualTo("tenant-b");
        verify(jdbcWorkflowRunDao).findRunByWorkflowAndIdempotencyKey("tenant-b", workflowId, "shared-key");
    }

    private WorkflowDefinitionView singleStepWorkflow(UUID workflowId, WorkflowStatus status) {
        return new WorkflowDefinitionView(
                workflowId,
                "sample-flow",
                1,
                null,
                status,
                FIXED_NOW,
                FIXED_NOW,
                List.of(step(UUID.randomUUID(), "only", "sample.task", jsonMapper.createObjectNode())),
                List.of()
        );
    }

    private static WorkflowStepView step(UUID id, String key, String type, ObjectNode config) {
        return new WorkflowStepView(id, key, "Name " + key, type, config, RetryPolicy.defaults(), FIXED_NOW);
    }

    private static WorkflowEdgeView edge(UUID fromId, String fromKey, UUID toId, String toKey) {
        return new WorkflowEdgeView(UUID.randomUUID(), fromId, fromKey, toId, toKey, FIXED_NOW);
    }

    private static TaskView taskByKey(List<TaskView> tasks, String stepKey) {
        return tasks.stream()
                .filter(task -> stepKey.equals(task.stepKey()))
                .findFirst()
                .orElseThrow();
    }
}
