package com.sutra.core.eventsaudit.internal;

import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.OutboxStatus;
import com.sutra.core.common.JsonbCodec;
import com.sutra.core.eventsaudit.ExecutionEventView;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/**
 * Shared {@link ResultSet} mapper for projecting {@code execution_events} rows into {@link ExecutionEventView}.
 */
final class ExecutionEventRowMapper {

    private ExecutionEventRowMapper() {
    }

    static ExecutionEventView mapRow(ResultSet rs, JsonbCodec jsonbCodec) throws SQLException {
        return new ExecutionEventView(
                rs.getLong("id"),
                rs.getObject("event_id", UUID.class),
                AggregateType.valueOf(rs.getString("aggregate_type")),
                rs.getObject("aggregate_id", UUID.class),
                rs.getObject("run_id", UUID.class),
                rs.getObject("task_id", UUID.class),
                rs.getString("event_type"),
                jsonbCodec.readTree(rs.getString("payload_text")),
                rs.getTimestamp("occurred_at").toInstant(),
                OutboxStatus.valueOf(rs.getString("outbox_status")),
                rs.getTimestamp("published_at") != null
                        ? rs.getTimestamp("published_at").toInstant()
                        : null
        );
    }
}
