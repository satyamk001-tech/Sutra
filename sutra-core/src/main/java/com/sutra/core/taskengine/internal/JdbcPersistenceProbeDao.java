package com.sutra.core.taskengine.internal;

import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.OutboxStatus;
import com.sutra.core.common.JsonbCodec;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import java.sql.Types;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Transactional JdbcClient persistence probe verifying PGobject JSONB binding and session timeouts.
 */
@Repository
public class JdbcPersistenceProbeDao {

    private final JdbcClient jdbcClient;
    private final TransactionTemplate transactionTemplate;
    private final JsonbCodec jsonbCodec;

    public JdbcPersistenceProbeDao(
            JdbcClient jdbcClient,
            TransactionTemplate transactionTemplate,
            JsonbCodec jsonbCodec
    ) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.transactionTemplate = Objects.requireNonNull(transactionTemplate, "transactionTemplate must not be null");
        this.jsonbCodec = Objects.requireNonNull(jsonbCodec, "jsonbCodec must not be null");
    }

    /**
     * Inserts a probe audit row into {@code execution_events} inside an explicit transaction and returns its generated id.
     */
    public long insertAuditEventProbe(
            UUID eventId,
            AggregateType aggregateType,
            UUID aggregateId,
            UUID runId,
            String eventType,
            Object payload
    ) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        Objects.requireNonNull(aggregateType, "aggregateType must not be null");
        Objects.requireNonNull(aggregateId, "aggregateId must not be null");
        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException("eventType must not be null or blank");
        }

        Long generatedId = transactionTemplate.execute(status -> jdbcClient.sql("""
                        INSERT INTO execution_events (
                            event_id,
                            aggregate_type,
                            aggregate_id,
                            run_id,
                            event_type,
                            payload,
                            outbox_status
                        ) VALUES (
                            :eventId,
                            :aggregateType,
                            :aggregateId,
                            :runId,
                            :eventType,
                            :payload,
                            :outboxStatus
                        )
                        RETURNING id
                        """)
                .param("eventId", eventId)
                .param("aggregateType", aggregateType.name())
                .param("aggregateId", aggregateId)
                .param("runId", runId, Types.OTHER)
                .param("eventType", eventType)
                .param("payload", jsonbCodec.toPgJsonb(payload))
                .param("outboxStatus", OutboxStatus.RECORDED.name())
                .query(Long.class)
                .single());

        if (generatedId == null) {
            throw new IllegalStateException("Expected generated execution_events.id for eventId=" + eventId);
        }
        return generatedId;
    }

    /**
     * Reads and parses the JSONB payload for the given {@code event_id} if present.
     */
    public Optional<JsonNode> findEventPayload(UUID eventId) {
        Objects.requireNonNull(eventId, "eventId must not be null");
        return jdbcClient.sql("""
                        SELECT payload::text
                        FROM execution_events
                        WHERE event_id = :eventId
                        """)
                .param("eventId", eventId)
                .query((rs, rowNum) -> jsonbCodec.readTree(rs.getString(1)))
                .optional();
    }

    /**
     * Reads PostgreSQL session timeout settings on a single pooled connection within one transaction.
     */
    public Map<String, String> readSessionTimeouts() {
        Map<String, String> timeouts = transactionTemplate.execute(status -> {
            Map<String, String> result = new LinkedHashMap<>();
            result.put("statement_timeout", jdbcClient.sql("SHOW statement_timeout").query(String.class).single());
            result.put("lock_timeout", jdbcClient.sql("SHOW lock_timeout").query(String.class).single());
            result.put(
                    "idle_in_transaction_session_timeout",
                    jdbcClient.sql("SHOW idle_in_transaction_session_timeout").query(String.class).single()
            );
            return result;
        });
        return timeouts == null ? Map.of() : Map.copyOf(timeouts);
    }
}
