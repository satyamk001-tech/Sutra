package com.sutra.core.scheduler.internal;

import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.WorkflowStatus;
import com.sutra.core.eventsaudit.ExecutionEventRecorder;
import com.sutra.core.eventsaudit.RecordExecutionEventCommand;
import com.sutra.core.scheduler.CreateScheduleCommand;
import com.sutra.core.scheduler.InvalidScheduleException;
import com.sutra.core.scheduler.MisfirePolicy;
import com.sutra.core.scheduler.ScheduleNotFoundException;
import com.sutra.core.scheduler.ScheduleService;
import com.sutra.core.scheduler.ScheduleStatus;
import com.sutra.core.scheduler.ScheduleType;
import com.sutra.core.scheduler.ScheduleView;
import com.sutra.core.taskengine.StartWorkflowRunCommand;
import com.sutra.core.taskengine.StartWorkflowRunResult;
import com.sutra.core.taskengine.WorkflowNotActiveException;
import com.sutra.core.taskengine.WorkflowRunService;
import com.sutra.core.workflow.WorkflowCatalogService;
import com.sutra.core.workflow.WorkflowDefinitionView;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Manages workflow trigger schedules (once, delayed, recurring cron) and due trigger execution.
 */
@Service
public class ScheduleServiceImpl implements ScheduleService {

    private static final int FIRE_BATCH_SIZE = 25;

    private final JdbcScheduleDao dao;
    private final WorkflowCatalogService workflowCatalogService;
    private final WorkflowRunService workflowRunService;
    private final ExecutionEventRecorder executionEventRecorder;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public ScheduleServiceImpl(
            JdbcScheduleDao dao,
            WorkflowCatalogService workflowCatalogService,
            WorkflowRunService workflowRunService,
            ExecutionEventRecorder executionEventRecorder,
            TransactionTemplate transactionTemplate,
            Clock clock
    ) {
        this.dao = Objects.requireNonNull(dao, "dao must not be null");
        this.workflowCatalogService = Objects.requireNonNull(
                workflowCatalogService, "workflowCatalogService must not be null");
        this.workflowRunService = Objects.requireNonNull(
                workflowRunService, "workflowRunService must not be null");
        this.executionEventRecorder = Objects.requireNonNull(
                executionEventRecorder, "executionEventRecorder must not be null");
        this.transactionTemplate = Objects.requireNonNull(
                transactionTemplate, "transactionTemplate must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public ScheduleView createSchedule(CreateScheduleCommand command) {
        Objects.requireNonNull(command, "command must not be null");

        WorkflowDefinitionView workflow = workflowCatalogService.getWorkflow(command.workflowId());
        if (workflow.status() != WorkflowStatus.ACTIVE) {
            throw new WorkflowNotActiveException(workflow.id(), workflow.status());
        }

        ZoneId zoneId = parseZoneId(command.zoneId());
        Instant now = clock.instant();
        String normalizedCron = normalizeAndValidateCron(command);
        Instant initialFireAt = computeInitialFireAt(command, normalizedCron, zoneId, now);
        UUID scheduleId = UUID.randomUUID();

        return transactionTemplate.execute(status -> {
            dao.insertSchedule(
                    scheduleId,
                    workflow.id(),
                    command.name(),
                    command.scheduleType(),
                    normalizedCron,
                    zoneId.getId(),
                    command.misfirePolicy(),
                    command.inputPayload(),
                    ScheduleStatus.ACTIVE,
                    initialFireAt,
                    now
            );

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("scheduleId", scheduleId.toString());
            payload.put("scheduleName", command.name());
            payload.put("scheduleType", command.scheduleType().name());
            payload.put("zoneId", zoneId.getId());
            payload.put("nextFireAt", initialFireAt.toString());

            executionEventRecorder.recordEvent(RecordExecutionEventCommand.recorded(
                    AggregateType.WORKFLOW,
                    workflow.id(),
                    null,
                    null,
                    "SCHEDULE_CREATED",
                    payload,
                    now
            ));

            return dao.findById(scheduleId)
                    .orElseThrow(() -> new ScheduleNotFoundException(scheduleId));
        });
    }

    @Override
    @Transactional(readOnly = true)
    public ScheduleView getSchedule(UUID scheduleId) {
        Objects.requireNonNull(scheduleId, "scheduleId must not be null");
        return dao.findById(scheduleId)
                .orElseThrow(() -> new ScheduleNotFoundException(scheduleId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ScheduleView> listSchedules(int limit) {
        int clamped = Math.max(1, Math.min(limit, 100));
        return dao.findRecentSchedules(clamped);
    }

    @Override
    public ScheduleView pauseSchedule(UUID scheduleId) {
        Objects.requireNonNull(scheduleId, "scheduleId must not be null");
        return transactionTemplate.execute(status -> {
            ScheduleView existing = dao.lockById(scheduleId)
                    .orElseThrow(() -> new ScheduleNotFoundException(scheduleId));
            if (existing.status() == ScheduleStatus.COMPLETED) {
                throw new InvalidScheduleException("Completed schedule cannot be paused: " + scheduleId);
            }
            Instant now = clock.instant();
            dao.updateScheduleState(scheduleId, ScheduleStatus.PAUSED, existing.nextFireAt(), now);
            return dao.findById(scheduleId)
                    .orElseThrow(() -> new ScheduleNotFoundException(scheduleId));
        });
    }

    @Override
    public ScheduleView resumeSchedule(UUID scheduleId) {
        Objects.requireNonNull(scheduleId, "scheduleId must not be null");
        return transactionTemplate.execute(status -> {
            ScheduleView existing = dao.lockById(scheduleId)
                    .orElseThrow(() -> new ScheduleNotFoundException(scheduleId));
            if (existing.status() == ScheduleStatus.COMPLETED) {
                throw new InvalidScheduleException("Completed schedule cannot be resumed: " + scheduleId);
            }
            Instant now = clock.instant();
            Instant nextFire = existing.nextFireAt();
            if (existing.scheduleType() == ScheduleType.CRON && (nextFire == null || !nextFire.isAfter(now))) {
                nextFire = existing.misfirePolicy() == MisfirePolicy.FIRE_NOW
                        ? now
                        : computeNextCronInstant(existing.cronExpression(), ZoneId.of(existing.zoneId()), now);
            }
            dao.updateScheduleState(scheduleId, ScheduleStatus.ACTIVE, nextFire, now);
            return dao.findById(scheduleId)
                    .orElseThrow(() -> new ScheduleNotFoundException(scheduleId));
        });
    }

    @Override
    public int fireDueSchedules() {
        List<UUID> dueIds = dao.findDueScheduleIds(FIRE_BATCH_SIZE);
        int firedCount = 0;

        for (UUID scheduleId : dueIds) {
            Boolean fired = transactionTemplate.execute(status -> fireSingleDueSchedule(scheduleId));
            if (Boolean.TRUE.equals(fired)) {
                firedCount++;
            }
        }
        return firedCount;
    }

    private boolean fireSingleDueSchedule(UUID scheduleId) {
        var lockedOpt = dao.lockDueByIdSkipLocked(scheduleId);
        if (lockedOpt.isEmpty()) {
            return false;
        }

        ScheduleView schedule = lockedOpt.get();
        Instant now = clock.instant();
        Instant slotTime = schedule.nextFireAt() != null ? schedule.nextFireAt() : now;
        String idempotencyKey = "sched:" + schedule.id() + ":" + slotTime.toEpochMilli();

        StartWorkflowRunResult started = workflowRunService.startRun(
                new StartWorkflowRunCommand(schedule.workflowId(), "SCHEDULE", idempotencyKey, schedule.inputPayload())
        );

        ScheduleStatus nextStatus = schedule.scheduleType() == ScheduleType.CRON
                ? ScheduleStatus.ACTIVE
                : ScheduleStatus.COMPLETED;
        Instant nextFire = schedule.scheduleType() == ScheduleType.CRON
                ? computeNextCronInstant(schedule.cronExpression(), ZoneId.of(schedule.zoneId()), now)
                : null;

        dao.markFired(schedule.id(), nextStatus, nextFire, now, started.run().id());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scheduleId", schedule.id().toString());
        payload.put("scheduleName", schedule.name());
        payload.put("runId", started.run().id().toString());
        payload.put("fireCount", schedule.fireCount() + 1);
        if (nextFire != null) {
            payload.put("nextFireAt", nextFire.toString());
        }

        executionEventRecorder.recordEvent(RecordExecutionEventCommand.recorded(
                AggregateType.WORKFLOW,
                schedule.workflowId(),
                started.run().id(),
                null,
                "SCHEDULE_FIRED",
                payload,
                now
        ));
        return true;
    }

    private static ZoneId parseZoneId(String rawZone) {
        try {
            return ZoneId.of(rawZone);
        } catch (Exception ex) {
            throw new InvalidScheduleException("Invalid time zone id: " + rawZone, ex);
        }
    }

    private static String normalizeAndValidateCron(CreateScheduleCommand command) {
        if (command.scheduleType() != ScheduleType.CRON) {
            return null;
        }
        String raw = command.cronExpression();
        if (raw == null || raw.isBlank()) {
            throw new InvalidScheduleException("cronExpression is required for CRON schedules");
        }
        String normalized = raw.trim().replaceAll("\\s+", " ");
        if (normalized.split(" ").length == 5) {
            normalized = "0 " + normalized;
        }
        if (!CronExpression.isValidExpression(normalized)) {
            throw new InvalidScheduleException("Invalid cron expression: " + raw);
        }
        return normalized;
    }

    private static Instant computeInitialFireAt(
            CreateScheduleCommand command,
            String normalizedCron,
            ZoneId zoneId,
            Instant now
    ) {
        return switch (command.scheduleType()) {
            case ONCE -> {
                if (command.runAt() == null) {
                    throw new InvalidScheduleException("runAt is required for ONCE schedules");
                }
                yield command.runAt();
            }
            case DELAYED -> {
                if (command.delay() == null || command.delay().isZero() || command.delay().isNegative()) {
                    throw new InvalidScheduleException("Positive delay is required for DELAYED schedules");
                }
                yield now.plus(command.delay());
            }
            case CRON -> computeNextCronInstant(normalizedCron, zoneId, now);
        };
    }

    static Instant computeNextCronInstant(String cronExpr, ZoneId zoneId, Instant reference) {
        CronExpression cron = CronExpression.parse(cronExpr);
        ZonedDateTime next = cron.next(ZonedDateTime.ofInstant(reference, zoneId));
        if (next == null) {
            throw new InvalidScheduleException("Cron expression produces no future execution time: " + cronExpr);
        }
        return next.toInstant();
    }
}
