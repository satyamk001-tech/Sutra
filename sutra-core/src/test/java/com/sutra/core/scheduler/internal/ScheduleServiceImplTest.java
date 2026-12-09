package com.sutra.core.scheduler.internal;

import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.WorkflowStatus;
import com.sutra.core.eventsaudit.ExecutionEventRecorder;
import com.sutra.core.scheduler.CreateScheduleCommand;
import com.sutra.core.scheduler.InvalidScheduleException;
import com.sutra.core.scheduler.MisfirePolicy;
import com.sutra.core.scheduler.ScheduleStatus;
import com.sutra.core.scheduler.ScheduleType;
import com.sutra.core.scheduler.ScheduleView;
import com.sutra.core.taskengine.StartWorkflowRunCommand;
import com.sutra.core.taskengine.StartWorkflowRunResult;
import com.sutra.core.taskengine.WorkflowRunService;
import com.sutra.core.taskengine.WorkflowRunView;
import com.sutra.core.workflow.WorkflowCatalogService;
import com.sutra.core.workflow.WorkflowDefinitionView;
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
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScheduleServiceImplTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-09T10:02:00Z");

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
    private JdbcScheduleDao dao;

    @Mock
    private WorkflowCatalogService workflowCatalogService;

    @Mock
    private WorkflowRunService workflowRunService;

    @Mock
    private ExecutionEventRecorder executionEventRecorder;

    private JsonMapper jsonMapper;
    private ScheduleServiceImpl service;

    @BeforeEach
    void setUp() {
        jsonMapper = JsonMapper.builder().build();
        service = new ScheduleServiceImpl(
                dao,
                workflowCatalogService,
                workflowRunService,
                executionEventRecorder,
                new TransactionTemplate(NO_OP_TX_MANAGER),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void normalizesFiveFieldCronWithTimezoneAndRejectsInvalidExpressions() {
        UUID workflowId = UUID.randomUUID();
        when(workflowCatalogService.getWorkflow(workflowId)).thenReturn(new WorkflowDefinitionView(
                workflowId, "order-workflow", 1, null, WorkflowStatus.ACTIVE,
                FIXED_NOW, FIXED_NOW, List.of(), List.of()
        ));

        when(dao.findById(any())).thenAnswer(invocation -> {
            UUID id = invocation.getArgument(0);
            return Optional.of(new ScheduleView(
                    id, workflowId, "every-5-min", ScheduleType.CRON, "0 */5 * * * *",
                    "Asia/Kolkata", MisfirePolicy.SKIP, jsonMapper.createObjectNode(),
                    ScheduleStatus.ACTIVE, Instant.parse("2026-12-09T10:05:00Z"),
                    null, null, 0L, FIXED_NOW, FIXED_NOW
            ));
        });

        ScheduleView created = service.createSchedule(new CreateScheduleCommand(
                workflowId, "every-5-min", ScheduleType.CRON, "*/5 * * * *",
                "Asia/Kolkata", MisfirePolicy.SKIP, null, null, null
        ));

        assertThat(created.cronExpression()).isEqualTo("0 */5 * * * *");
        assertThat(created.nextFireAt()).isEqualTo(Instant.parse("2026-12-09T10:05:00Z"));

        assertThatThrownBy(() -> service.createSchedule(new CreateScheduleCommand(
                workflowId, "bad-cron", ScheduleType.CRON, "not a cron",
                "UTC", MisfirePolicy.SKIP, null, null, null
        ))).isInstanceOf(InvalidScheduleException.class);

        assertThatThrownBy(() -> service.createSchedule(new CreateScheduleCommand(
                workflowId, "bad-zone", ScheduleType.DELAYED, null,
                "Mars/Olympus", MisfirePolicy.SKIP, null, Duration.ofMinutes(1), null
        ))).isInstanceOf(InvalidScheduleException.class);
    }

    @Test
    void firesDueOnceAndCronSchedulesWithDeterministicIdempotencyKeys() {
        UUID workflowId = UUID.randomUUID();
        UUID onceId = UUID.randomUUID();
        UUID cronId = UUID.randomUUID();
        UUID run1Id = UUID.randomUUID();
        UUID run2Id = UUID.randomUUID();
        Instant dueSlot = Instant.parse("2026-12-09T10:00:00Z");

        when(dao.findDueScheduleIds(25)).thenReturn(List.of(onceId, cronId));
        when(dao.lockDueByIdSkipLocked(onceId)).thenReturn(Optional.of(new ScheduleView(
                onceId, workflowId, "one-shot", ScheduleType.ONCE, null, "UTC",
                MisfirePolicy.FIRE_NOW, jsonMapper.createObjectNode().put("orderId", "s1"),
                ScheduleStatus.ACTIVE, dueSlot, null, null, 0L, dueSlot, dueSlot
        )));
        when(dao.lockDueByIdSkipLocked(cronId)).thenReturn(Optional.of(new ScheduleView(
                cronId, workflowId, "cron-5m", ScheduleType.CRON, "0 */5 * * * *", "UTC",
                MisfirePolicy.SKIP, jsonMapper.createObjectNode(),
                ScheduleStatus.ACTIVE, dueSlot, null, null, 2L, dueSlot, dueSlot
        )));

        when(workflowRunService.startRun(any()))
                .thenReturn(new StartWorkflowRunResult(runView(run1Id, workflowId), true))
                .thenReturn(new StartWorkflowRunResult(runView(run2Id, workflowId), true));

        int fired = service.fireDueSchedules();

        assertThat(fired).isEqualTo(2);

        ArgumentCaptor<StartWorkflowRunCommand> cmdCaptor = ArgumentCaptor.forClass(StartWorkflowRunCommand.class);
        verify(workflowRunService, org.mockito.Mockito.times(2)).startRun(cmdCaptor.capture());
        assertThat(cmdCaptor.getAllValues().get(0).idempotencyKey())
                .isEqualTo("sched:" + onceId + ":" + dueSlot.toEpochMilli());
        assertThat(cmdCaptor.getAllValues().get(0).triggerType()).isEqualTo("SCHEDULE");

        verify(dao).markFired(onceId, ScheduleStatus.COMPLETED, null, FIXED_NOW, run1Id);
        verify(dao).markFired(
                eq(cronId),
                eq(ScheduleStatus.ACTIVE),
                eq(Instant.parse("2026-12-09T10:05:00Z")),
                eq(FIXED_NOW),
                eq(run2Id)
        );
    }

    @Test
    void resumeAdvancesCronFireTimeAccordingToMisfirePolicy() {
        UUID scheduleId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();
        Instant staleSlot = FIXED_NOW.minusSeconds(600);

        ScheduleView pausedCron = new ScheduleView(
                scheduleId, workflowId, "cron-skip", ScheduleType.CRON, "0 */5 * * * *", "UTC",
                MisfirePolicy.SKIP, jsonMapper.createObjectNode(),
                ScheduleStatus.PAUSED, staleSlot, null, null, 0L, staleSlot, staleSlot
        );
        when(dao.lockById(scheduleId)).thenReturn(Optional.of(pausedCron));
        when(dao.findById(scheduleId)).thenReturn(Optional.of(new ScheduleView(
                scheduleId, workflowId, "cron-skip", ScheduleType.CRON, "0 */5 * * * *", "UTC",
                MisfirePolicy.SKIP, jsonMapper.createObjectNode(),
                ScheduleStatus.ACTIVE, Instant.parse("2026-12-09T10:05:00Z"),
                null, null, 0L, staleSlot, FIXED_NOW
        )));

        ScheduleView resumed = service.resumeSchedule(scheduleId);

        assertThat(resumed.status()).isEqualTo(ScheduleStatus.ACTIVE);
        verify(dao).updateScheduleState(
                scheduleId,
                ScheduleStatus.ACTIVE,
                Instant.parse("2026-12-09T10:05:00Z"),
                FIXED_NOW
        );
    }

    private WorkflowRunView runView(UUID runId, UUID workflowId) {
        return new WorkflowRunView(
                runId, workflowId, RunStatus.RUNNING, "SCHEDULE", null,
                jsonMapper.createObjectNode(), null, null, 0L,
                FIXED_NOW, FIXED_NOW, null, null, List.of()
        );
    }
}
