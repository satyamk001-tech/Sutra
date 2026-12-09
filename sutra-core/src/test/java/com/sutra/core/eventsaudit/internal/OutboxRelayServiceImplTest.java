package com.sutra.core.eventsaudit.internal;

import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.OutboxStatus;
import com.sutra.core.eventsaudit.ExecutionEventView;
import com.sutra.core.eventsaudit.OutboxPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxRelayServiceImplTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-09T10:30:00Z");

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
    private JdbcOutboxDao outboxDao;

    @Mock
    private OutboxPublisher publisher;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private OutboxRelayServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new OutboxRelayServiceImpl(
                outboxDao,
                List.of(publisher),
                new TransactionTemplate(NO_OP_TX_MANAGER),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void relaysBatchAndMarksFailuresPendingForRetry() {
        ExecutionEventView first = sampleEvent(101L, "RUN_STARTED");
        ExecutionEventView second = sampleEvent(102L, "TASK_COMPLETED");
        when(outboxDao.lockPendingBatch(25)).thenReturn(List.of(first, second));
        doNothing().when(publisher).publish(first);
        doThrow(new IllegalStateException("downstream unavailable")).when(publisher).publish(second);

        int published = service.relayPendingEvents(25);

        assertThat(published).isEqualTo(1);
        verify(outboxDao).markPublished(101L, FIXED_NOW);
        verify(outboxDao, never()).markPublished(102L, FIXED_NOW);
        verify(outboxDao).recordDeliveryFailure(102L, 5, "downstream unavailable");
    }

    @Test
    void tracksDeadLetterCountListsAndReplaysDeadLetterEvents() {
        UUID dlqEventId = UUID.randomUUID();
        when(outboxDao.countDeadLettered()).thenReturn(2L);
        when(outboxDao.findDeadLetterEvents(100)).thenReturn(List.of(sampleEvent(201L, "RUN_FAILED")));
        when(outboxDao.requeueDeadLetterEvent(dlqEventId)).thenReturn(true);

        assertThat(service.countDeadLetterOutboxEvents()).isEqualTo(2L);
        assertThat(service.listDeadLetterEvents(500)).hasSize(1);
        assertThat(service.replayDeadLetterEvent(dlqEventId)).isTrue();
    }

    @Test
    void countsPendingOutboxRows() {
        when(outboxDao.countPending()).thenReturn(7L);

        assertThat(service.countPendingOutboxEvents()).isEqualTo(7L);
        verify(outboxDao).countPending();
    }

    private ExecutionEventView sampleEvent(long id, String type) {
        return new ExecutionEventView(
                id,
                UUID.randomUUID(),
                AggregateType.RUN,
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                type,
                jsonMapper.createObjectNode().put("stepKey", "validate-payment"),
                FIXED_NOW.minusSeconds(5),
                OutboxStatus.RECORDED,
                null
        );
    }
}
