package com.sutra.core.eventsaudit.internal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JdbcIdempotentEventConsumerTest {

    @Mock(answer = Answers.RETURNS_SELF)
    private JdbcClient.StatementSpec statementSpec;

    @Mock
    private JdbcClient jdbcClient;

    @Test
    void returnsTrueOnFirstInsertAndFalseOnDuplicateDelivery() {
        UUID eventId = UUID.randomUUID();
        when(jdbcClient.sql(anyString())).thenReturn(statementSpec);
        when(statementSpec.param(anyString(), any())).thenReturn(statementSpec);
        when(statementSpec.param(anyString(), any(), anyInt())).thenReturn(statementSpec);
        when(statementSpec.update()).thenReturn(1, 0);

        JdbcIdempotentEventConsumer consumer = new JdbcIdempotentEventConsumer(
                jdbcClient,
                Clock.fixed(Instant.parse("2026-12-09T12:00:00Z"), ZoneOffset.UTC)
        );

        assertThat(consumer.markProcessedIfNew("billing-consumer", eventId)).isTrue();
        assertThat(consumer.markProcessedIfNew("billing-consumer", eventId)).isFalse();
    }

    @Test
    void rejectsBlankConsumerGroup() {
        JdbcIdempotentEventConsumer consumer = new JdbcIdempotentEventConsumer(jdbcClient, Clock.systemUTC());
        assertThatThrownBy(() -> consumer.markProcessedIfNew(" ", UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("consumerGroup");
    }
}
