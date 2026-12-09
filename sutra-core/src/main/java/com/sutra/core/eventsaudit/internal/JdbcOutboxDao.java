package com.sutra.core.eventsaudit.internal;

import com.sutra.core.common.JsonbCodec;
import com.sutra.core.common.PgTimestamps;
import com.sutra.core.eventsaudit.ExecutionEventView;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Low-level JDBC access for transactional outbox claiming, DLQ tracking, and status updates over {@code execution_events}.
 */
@Repository
class JdbcOutboxDao {

    private final JdbcClient jdbcClient;
    private final JsonbCodec jsonbCodec;

    JdbcOutboxDao(JdbcClient jdbcClient, JsonbCodec jsonbCodec) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.jsonbCodec = Objects.requireNonNull(jsonbCodec, "jsonbCodec must not be null");
    }

    List<ExecutionEventView> lockPendingBatch(int limit) {
        return jdbcClient.sql("""
                        SELECT id,
                               event_id,
                               aggregate_type,
                               aggregate_id,
                               run_id,
                               task_id,
                               event_type,
                               payload::text AS payload_text,
                               occurred_at,
                               outbox_status,
                               published_at
                        FROM execution_events
                        WHERE outbox_status IN ('RECORDED', 'PENDING')
                        ORDER BY id ASC
                        FOR UPDATE SKIP LOCKED
                        LIMIT :limit
                        """)
                .param("limit", limit)
                .query((rs, rowNum) -> ExecutionEventRowMapper.mapRow(rs, jsonbCodec))
                .list();
    }

    void markPublished(long id, Instant publishedAt) {
        jdbcClient.sql("""
                        UPDATE execution_events
                        SET outbox_status = 'PUBLISHED',
                            published_at = :publishedAt,
                            last_error = NULL
                        WHERE id = :id
                        """)
                .param("id", id)
                .param("publishedAt", PgTimestamps.toUtc(publishedAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    void markPending(long id) {
        jdbcClient.sql("""
                        UPDATE execution_events
                        SET outbox_status = 'PENDING'
                        WHERE id = :id
                          AND outbox_status = 'RECORDED'
                        """)
                .param("id", id)
                .update();
    }

    boolean recordDeliveryFailure(long id, int maxRetries, String errorMessage) {
        String truncatedError = errorMessage != null && errorMessage.length() > 1000
                ? errorMessage.substring(0, 1000)
                : errorMessage;
        String newStatus = jdbcClient.sql("""
                        UPDATE execution_events
                        SET retry_count = retry_count + 1,
                            last_error = :lastError,
                            outbox_status = CASE
                                WHEN retry_count + 1 >= :maxRetries THEN 'DEAD_LETTERED'
                                ELSE 'PENDING'
                            END
                        WHERE id = :id
                          AND outbox_status IN ('RECORDED', 'PENDING')
                        RETURNING outbox_status
                        """)
                .param("id", id)
                .param("maxRetries", Math.max(1, maxRetries))
                .param("lastError", truncatedError, Types.VARCHAR)
                .query(String.class)
                .optional()
                .orElse("PENDING");
        return "DEAD_LETTERED".equals(newStatus);
    }

    long countPending() {
        Long count = jdbcClient.sql("""
                        SELECT count(*)
                        FROM execution_events
                        WHERE outbox_status IN ('RECORDED', 'PENDING')
                        """)
                .query(Long.class)
                .single();
        return count != null ? count : 0L;
    }

    long countDeadLettered() {
        Long count = jdbcClient.sql("""
                        SELECT count(*)
                        FROM execution_events
                        WHERE outbox_status = 'DEAD_LETTERED'
                        """)
                .query(Long.class)
                .single();
        return count != null ? count : 0L;
    }

    List<ExecutionEventView> findDeadLetterEvents(int limit) {
        return jdbcClient.sql("""
                        SELECT id,
                               event_id,
                               aggregate_type,
                               aggregate_id,
                               run_id,
                               task_id,
                               event_type,
                               payload::text AS payload_text,
                               occurred_at,
                               outbox_status,
                               published_at
                        FROM execution_events
                        WHERE outbox_status = 'DEAD_LETTERED'
                        ORDER BY id DESC
                        LIMIT :limit
                        """)
                .param("limit", limit)
                .query((rs, rowNum) -> ExecutionEventRowMapper.mapRow(rs, jsonbCodec))
                .list();
    }

    boolean requeueDeadLetterEvent(UUID eventId) {
        int updated = jdbcClient.sql("""
                        UPDATE execution_events
                        SET outbox_status = 'PENDING',
                            retry_count = 0,
                            last_error = NULL
                        WHERE event_id = :eventId
                          AND outbox_status = 'DEAD_LETTERED'
                        """)
                .param("eventId", eventId)
                .update();
        return updated > 0;
    }
}
