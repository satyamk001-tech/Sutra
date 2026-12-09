package com.sutra.core.eventsaudit.internal;

import com.sutra.core.common.JsonbCodec;
import com.sutra.core.common.PgTimestamps;
import com.sutra.core.eventsaudit.ExecutionAuditQueryService;
import com.sutra.core.eventsaudit.ExecutionEventRecorder;
import com.sutra.core.eventsaudit.ExecutionEventView;
import com.sutra.core.eventsaudit.RecordExecutionEventCommand;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * JDBC-backed execution event recorder and query service operating over {@code execution_events}.
 */
@Service
public class JdbcExecutionAuditService implements ExecutionEventRecorder, ExecutionAuditQueryService {

    private final JdbcClient jdbcClient;
    private final JsonbCodec jsonbCodec;
    private final Clock clock;

    public JdbcExecutionAuditService(JdbcClient jdbcClient, JsonbCodec jsonbCodec, Clock clock) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.jsonbCodec = Objects.requireNonNull(jsonbCodec, "jsonbCodec must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordEvent(RecordExecutionEventCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Instant occurredAt = command.occurredAt() != null ? command.occurredAt() : clock.instant();

        jdbcClient.sql("""
                        INSERT INTO execution_events (
                            event_id,
                            aggregate_type,
                            aggregate_id,
                            run_id,
                            task_id,
                            event_type,
                            payload,
                            occurred_at,
                            outbox_status
                        ) VALUES (
                            :eventId,
                            :aggregateType,
                            :aggregateId,
                            :runId,
                            :taskId,
                            :eventType,
                            :payload,
                            :occurredAt,
                            :outboxStatus
                        )
                        """)
                .param("eventId", UUID.randomUUID())
                .param("aggregateType", command.aggregateType().name())
                .param("aggregateId", command.aggregateId())
                .param("runId", command.runId(), Types.OTHER)
                .param("taskId", command.taskId(), Types.OTHER)
                .param("eventType", command.eventType())
                .param("payload", jsonbCodec.toPgJsonb(command.payload()))
                .param("occurredAt", PgTimestamps.toUtc(occurredAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("outboxStatus", command.outboxStatus().name())
                .update();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordEvents(List<RecordExecutionEventCommand> commands) {
        if (commands == null || commands.isEmpty()) {
            return;
        }
        for (RecordExecutionEventCommand command : commands) {
            recordEvent(command);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public long countEventsForRun(UUID runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        Long count = jdbcClient.sql("""
                        SELECT count(*)
                        FROM execution_events
                        WHERE run_id = :runId
                        """)
                .param("runId", runId)
                .query(Long.class)
                .single();
        return count != null ? count : 0L;
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> listEventTypesForRun(UUID runId) {
        Objects.requireNonNull(runId, "runId must not be null");
        return jdbcClient.sql("""
                        SELECT event_type
                        FROM execution_events
                        WHERE run_id = :runId
                        ORDER BY id ASC
                        """)
                .param("runId", runId)
                .query(String.class)
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ExecutionEventView> listEventsForRun(UUID runId) {
        Objects.requireNonNull(runId, "runId must not be null");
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
                        WHERE run_id = :runId
                        ORDER BY id ASC
                        """)
                .param("runId", runId)
                .query((rs, rowNum) -> ExecutionEventRowMapper.mapRow(rs, jsonbCodec))
                .list();
    }
}
