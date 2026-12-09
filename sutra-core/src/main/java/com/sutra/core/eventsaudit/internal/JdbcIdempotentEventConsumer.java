package com.sutra.core.eventsaudit.internal;

import com.sutra.core.common.PgTimestamps;
import com.sutra.core.eventsaudit.IdempotentEventConsumer;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Types;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;

/**
 * PostgreSQL-backed idempotent consumer deduplication table gateway ({@code processed_outbox_events}).
 */
@Service
public class JdbcIdempotentEventConsumer implements IdempotentEventConsumer {

    private final JdbcClient jdbcClient;
    private final Clock clock;

    public JdbcIdempotentEventConsumer(JdbcClient jdbcClient, Clock clock) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    @Transactional
    public boolean markProcessedIfNew(String consumerGroup, UUID eventId) {
        if (consumerGroup == null || consumerGroup.isBlank()) {
            throw new IllegalArgumentException("consumerGroup must not be blank");
        }
        Objects.requireNonNull(eventId, "eventId must not be null");

        int inserted = jdbcClient.sql("""
                        INSERT INTO processed_outbox_events (consumer_group, event_id, processed_at)
                        VALUES (:consumerGroup, :eventId, :processedAt)
                        ON CONFLICT (consumer_group, event_id) DO NOTHING
                        """)
                .param("consumerGroup", consumerGroup.trim())
                .param("eventId", eventId)
                .param("processedAt", PgTimestamps.toUtc(clock.instant()), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        return inserted > 0;
    }
}
