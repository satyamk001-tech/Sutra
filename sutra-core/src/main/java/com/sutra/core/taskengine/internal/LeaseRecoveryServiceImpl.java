package com.sutra.core.taskengine.internal;

import com.sutra.contracts.model.RunStatus;
import com.sutra.core.eventsaudit.ExecutionEventRecorder;
import com.sutra.core.eventsaudit.RecordExecutionEventCommand;
import com.sutra.core.taskengine.LeaseRecoveryService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Periodically reclaims expired worker task leases using run-first lock ordering and audit recording.
 */
@Service
public class LeaseRecoveryServiceImpl implements LeaseRecoveryService {

    private static final int BATCH_SIZE = 50;
    private static final String LEASE_EXPIRED_MESSAGE = "Worker lease expired before completion";

    private final JdbcTaskDispatchDao dao;
    private final ExecutionEventRecorder executionEventRecorder;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public LeaseRecoveryServiceImpl(
            JdbcTaskDispatchDao dao,
            ExecutionEventRecorder executionEventRecorder,
            TransactionTemplate transactionTemplate,
            Clock clock
    ) {
        this.dao = Objects.requireNonNull(dao, "dao must not be null");
        this.executionEventRecorder = Objects.requireNonNull(
                executionEventRecorder, "executionEventRecorder must not be null");
        this.transactionTemplate = Objects.requireNonNull(
                transactionTemplate, "transactionTemplate must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public int recoverExpiredLeases() {
        List<JdbcTaskDispatchDao.ExpiredTaskCandidate> candidates = dao.findExpiredRunningCandidates(BATCH_SIZE);
        int recovered = 0;

        for (JdbcTaskDispatchDao.ExpiredTaskCandidate candidate : candidates) {
            Boolean transitioned = TaskFailureTransitionSupport.executeWithDeadlockRetry(
                    () -> transactionTemplate.execute(status -> recoverSingleCandidate(candidate))
            );
            if (Boolean.TRUE.equals(transitioned)) {
                recovered++;
            }
        }
        return recovered;
    }

    private boolean recoverSingleCandidate(JdbcTaskDispatchDao.ExpiredTaskCandidate candidate) {
        RunStatus runStatus = dao.lockRunForUpdate(candidate.runId());
        var expiredOpt = dao.lockExpiredRunningTask(candidate.taskId());
        if (expiredOpt.isEmpty()) {
            return false;
        }

        JdbcTaskDispatchDao.FencedTaskSnapshot snapshot = expiredOpt.get();
        Long durationMs = snapshot.startedAt() != null
                ? Math.max(0L, Duration.between(snapshot.startedAt(), snapshot.finishedAt()).toMillis())
                : null;

        dao.markAttemptTimedOut(
                snapshot.taskId(),
                snapshot.fencingToken(),
                snapshot.finishedAt(),
                durationMs
        );

        Instant eventTime = clock.instant();
        List<RecordExecutionEventCommand> events = new ArrayList<>();
        TaskFailureTransitionSupport.transitionFailedOrExpiredTask(
                dao,
                snapshot,
                runStatus,
                LEASE_EXPIRED_MESSAGE,
                true,
                "TASK_LEASE_EXPIRED_RETRY_SCHEDULED",
                "TASK_LEASE_EXPIRED_FAILED",
                eventTime,
                events
        );
        executionEventRecorder.recordEvents(events);
        return true;
    }
}
