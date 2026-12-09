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

/**
 * Low-level JDBC access for transactional outbox claiming and status updates over {@code execution_events}.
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
                            published_at = :publishedAt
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
}
