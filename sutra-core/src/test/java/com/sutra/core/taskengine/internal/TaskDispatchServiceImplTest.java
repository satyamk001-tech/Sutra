package com.sutra.core.taskengine.internal;

import com.sutra.contracts.dto.ClaimedTask;
import com.sutra.contracts.dto.HeartbeatResult;
import com.sutra.contracts.model.BackoffStrategy;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import com.sutra.contracts.spi.StaleLeaseException;
import com.sutra.core.common.JsonbCodec;
import com.sutra.core.eventsaudit.ExecutionEventRecorder;
import com.sutra.core.eventsaudit.RecordExecutionEventCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TaskDispatchServiceImplTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-09T08:00:00Z");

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
    private JdbcTaskDispatchDao dao;

    @Mock
    private ExecutionEventRecorder executionEventRecorder;

    private JsonMapper jsonMapper;
    private TaskDispatchServiceImpl service;

    @BeforeEach
    void setUp() {
        jsonMapper = JsonMapper.builder().build();
        service = new TaskDispatchServiceImpl(
                dao,
                executionEventRecorder,
                new TransactionTemplate(NO_OP_TX_MANAGER),
                new JsonbCodec(jsonMapper),
                jsonMapper,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void claimNextTaskRecordsAttemptAndClaimedEvent() {
        UUID workerId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        ClaimedTask claimed = new ClaimedTask(
                taskId,
                runId,
                "validate-payment",
                "payment.validate",
                "{\"orderId\":\"ord-1\"}",
                1,
                3,
                1L,
                FIXED_NOW.plusSeconds(30)
        );

        when(dao.claimNextTask(workerId, List.of("payment.validate"), Duration.ofSeconds(30)))
                .thenReturn(Optional.of(claimed));

        Optional<ClaimedTask> result = service.claimNextTask(
                workerId, List.of("payment.validate"), Duration.ofSeconds(30));

        assertThat(result).contains(claimed);
        verify(dao).insertTaskAttempt(any(UUID.class), eq(taskId), eq(runId), eq(1), eq(1L), eq(workerId));
        verify(executionEventRecorder).recordEvent(any(RecordExecutionEventCommand.class));
    }

    @Test
    void renewLeaseReflectsRunCancellationAndStaleLoss() {
        UUID taskId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        Instant renewedExpiry = FIXED_NOW.plusSeconds(30);

        when(dao.renewFencedLease(taskId, workerId, 2L, Duration.ofSeconds(30)))
                .thenReturn(Optional.of(new JdbcTaskDispatchDao.RenewedLeaseRow(runId, renewedExpiry)));
        when(dao.findRunStatus(runId)).thenReturn(Optional.of(RunStatus.CANCELLING));

        HeartbeatResult cancelling = service.renewLease(taskId, workerId, 2L, Duration.ofSeconds(30));
        assertThat(cancelling.leaseRenewed()).isTrue();
        assertThat(cancelling.cancelRequested()).isTrue();
        assertThat(cancelling.runStatus()).isEqualTo(RunStatus.CANCELLING);

        when(dao.renewFencedLease(taskId, workerId, 1L, Duration.ofSeconds(30)))
                .thenReturn(Optional.empty());
        when(dao.findRunStatusByTaskId(taskId)).thenReturn(Optional.of(RunStatus.RUNNING));

        HeartbeatResult stale = service.renewLease(taskId, workerId, 1L, Duration.ofSeconds(30));
        assertThat(stale.leaseRenewed()).isFalse();
        assertThat(stale.cancelRequested()).isFalse();
    }

    @Test
    void completeTaskRejectsStaleFencingToken() {
        UUID taskId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();

        when(dao.markTaskSucceededIfFenced(eq(taskId), eq(workerId), eq(1L), any(JsonNode.class)))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.completeTask(taskId, workerId, 1L, "{}"))
                .isInstanceOf(StaleLeaseException.class);
    }

    @Test
    void completeTaskUnlocksJoinChildWithMergedUpstreamOutputsAndRollsUpRun() {
        UUID workerId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID parentTaskId = UUID.randomUUID();
        UUID joinChildId = UUID.randomUUID();

        JdbcTaskDispatchDao.FencedTaskSnapshot snapshot = new JdbcTaskDispatchDao.FencedTaskSnapshot(
                parentTaskId,
                runId,
                "fraud-check",
                1,
                3,
                BackoffStrategy.EXPONENTIAL,
                5,
                2.0,
                FIXED_NOW.minusSeconds(2),
                FIXED_NOW
        );

        when(dao.markTaskSucceededIfFenced(eq(parentTaskId), eq(workerId), eq(1L), any(JsonNode.class)))
                .thenReturn(Optional.of(snapshot));
        when(dao.markOutgoingDependenciesSatisfied(parentTaskId)).thenReturn(List.of(joinChildId));
        when(dao.lockRunForUpdate(runId)).thenReturn(RunStatus.RUNNING);
        when(dao.lockTasksInOrder(List.of(joinChildId))).thenReturn(List.of(
                new JdbcTaskDispatchDao.LockedChildTask(
                        joinChildId,
                        "arrange-shipment",
                        "shipping.arrange",
                        TaskStatus.PENDING,
                        jsonMapper.createObjectNode().put("orderId", "ord-1"),
                        1
                )
        ));
        when(dao.loadSatisfiedParentOutputs(joinChildId)).thenReturn(Map.of(
                "reserve-inventory", jsonMapper.createObjectNode().put("reserved", true),
                "fraud-check", jsonMapper.createObjectNode().put("risk", "LOW")
        ));
        when(dao.countNonSucceededOrCancelledTasks(runId)).thenReturn(1L);
        when(dao.countActiveTasks(runId)).thenReturn(1L);

        service.completeTask(parentTaskId, workerId, 1L, "{\"risk\":\"LOW\"}");

        ArgumentCaptor<JsonNode> mergedInputCaptor = ArgumentCaptor.forClass(JsonNode.class);
        verify(dao).unlockChildTaskReady(eq(joinChildId), mergedInputCaptor.capture());
        JsonNode merged = mergedInputCaptor.getValue();
        assertThat(merged.path("orderId").asString()).isEqualTo("ord-1");
        assertThat(merged.path("upstreamOutputs").path("reserve-inventory").path("reserved").asBoolean()).isTrue();
        assertThat(merged.path("upstreamOutputs").path("fraud-check").path("risk").asString()).isEqualTo("LOW");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RecordExecutionEventCommand>> eventsCaptor = ArgumentCaptor.forClass(List.class);
        verify(executionEventRecorder).recordEvents(eventsCaptor.capture());
        assertThat(eventsCaptor.getValue())
                .extracting(RecordExecutionEventCommand::eventType)
                .containsExactly("TASK_SUCCEEDED", "TASK_READY");
    }

    @Test
    void failTaskSchedulesRetryOrCascadesUpstreamFailure() {
        UUID workerId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID downstreamId = UUID.randomUUID();

        JdbcTaskDispatchDao.FencedTaskSnapshot retryableSnapshot = new JdbcTaskDispatchDao.FencedTaskSnapshot(
                taskId,
                runId,
                "validate-payment",
                1,
                3,
                BackoffStrategy.FIXED,
                5,
                1.0,
                FIXED_NOW.minusSeconds(1),
                FIXED_NOW
        );

        when(dao.lockFencedRunningTask(taskId, workerId, 1L)).thenReturn(Optional.of(retryableSnapshot));
        when(dao.lockRunForUpdate(runId)).thenReturn(RunStatus.RUNNING);

        service.failTask(taskId, workerId, 1L, "timeout", null, true);

        verify(dao).scheduleTaskRetry(eq(taskId), anyLong(), eq("timeout"));

        JdbcTaskDispatchDao.FencedTaskSnapshot exhaustedSnapshot = new JdbcTaskDispatchDao.FencedTaskSnapshot(
                taskId,
                runId,
                "validate-payment",
                3,
                3,
                BackoffStrategy.FIXED,
                5,
                1.0,
                FIXED_NOW.minusSeconds(1),
                FIXED_NOW
        );

        when(dao.lockFencedRunningTask(taskId, workerId, 3L)).thenReturn(Optional.of(exhaustedSnapshot));
        when(dao.lockEligibleDownstreamTasksForUpstreamFailure(taskId)).thenReturn(List.of(
                new JdbcTaskDispatchDao.LockedChildTask(
                        downstreamId,
                        "arrange-shipment",
                        "shipping.arrange",
                        TaskStatus.PENDING,
                        jsonMapper.createObjectNode(),
                        1
                )
        ));
        when(dao.countActiveTasks(runId)).thenReturn(0L);

        service.failTask(taskId, workerId, 3L, "card declined", null, true);

        verify(dao).markTaskTerminalFailed(taskId, "card declined");
        verify(dao).markTasksUpstreamFailed(eq(List.of(downstreamId)), any(String.class));
        verify(dao).markRunFailed(eq(runId), any(String.class));
    }
}
