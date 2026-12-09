package com.sutra.core.taskengine.internal;

import com.sutra.contracts.model.BackoffStrategy;
import com.sutra.contracts.model.RunStatus;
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

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LeaseRecoveryServiceImplTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-09T09:00:00Z");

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

    private LeaseRecoveryServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new LeaseRecoveryServiceImpl(
                dao,
                executionEventRecorder,
                new TransactionTemplate(NO_OP_TX_MANAGER),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void reclaimsExpiredLeasesAndSkipsConcurrentlyRenewedTasks() {
        UUID runId = UUID.randomUUID();
        UUID expiredTaskId = UUID.randomUUID();
        UUID renewedTaskId = UUID.randomUUID();

        when(dao.findExpiredRunningCandidates(50)).thenReturn(List.of(
                new JdbcTaskDispatchDao.ExpiredTaskCandidate(expiredTaskId, runId),
                new JdbcTaskDispatchDao.ExpiredTaskCandidate(renewedTaskId, runId)
        ));
        when(dao.lockRunForUpdate(runId)).thenReturn(RunStatus.RUNNING);
        when(dao.lockExpiredRunningTask(expiredTaskId)).thenReturn(Optional.of(
                new JdbcTaskDispatchDao.FencedTaskSnapshot(
                        expiredTaskId,
                        runId,
                        "validate-payment",
                        1,
                        3,
                        BackoffStrategy.FIXED,
                        5,
                        1.0,
                        FIXED_NOW.minusSeconds(40),
                        FIXED_NOW,
                        1L
                )
        ));
        when(dao.lockExpiredRunningTask(renewedTaskId)).thenReturn(Optional.empty());

        int count = service.recoverExpiredLeases();

        assertThat(count).isEqualTo(1);
        verify(dao).markAttemptTimedOut(eq(expiredTaskId), eq(1L), eq(FIXED_NOW), anyLong());
        verify(dao).scheduleTaskRetry(eq(expiredTaskId), anyLong(), eq("Worker lease expired before completion"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RecordExecutionEventCommand>> captor = ArgumentCaptor.forClass(List.class);
        verify(executionEventRecorder).recordEvents(captor.capture());
        assertThat(captor.getValue())
                .extracting(RecordExecutionEventCommand::eventType)
                .containsExactly("TASK_LEASE_EXPIRED_RETRY_SCHEDULED");
    }
}
