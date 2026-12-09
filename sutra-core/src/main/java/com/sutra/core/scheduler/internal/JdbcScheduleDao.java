package com.sutra.core.scheduler.internal;

import com.sutra.core.common.JsonbCodec;
import com.sutra.core.scheduler.MisfirePolicy;
import com.sutra.core.scheduler.ScheduleStatus;
import com.sutra.core.scheduler.ScheduleType;
import com.sutra.core.scheduler.ScheduleView;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC persistence operations over {@code workflow_schedules}.
 */
@Repository
public class JdbcScheduleDao {

    private final JdbcClient jdbcClient;
    private final JsonbCodec jsonbCodec;

    public JdbcScheduleDao(JdbcClient jdbcClient, JsonbCodec jsonbCodec) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.jsonbCodec = Objects.requireNonNull(jsonbCodec, "jsonbCodec must not be null");
    }

    public void insertSchedule(
            UUID id,
            UUID workflowId,
            String name,
            ScheduleType scheduleType,
            String cronExpression,
            String zoneId,
            MisfirePolicy misfirePolicy,
            JsonNode inputPayload,
            ScheduleStatus status,
            Instant nextFireAt,
            Instant now
    ) {
        jdbcClient.sql("""
                        INSERT INTO workflow_schedules (
                            id,
                            workflow_id,
                            name,
                            schedule_type,
                            cron_expression,
                            zone_id,
                            misfire_policy,
                            input_payload,
                            status,
                            next_fire_at,
                            fire_count,
                            created_at,
                            updated_at
                        ) VALUES (
                            :id,
                            :workflowId,
                            :name,
                            :scheduleType,
                            :cronExpression,
                            :zoneId,
                            :misfirePolicy,
                            :inputPayload,
                            :status,
                            :nextFireAt,
                            0,
                            :createdAt,
                            :updatedAt
                        )
                        """)
                .param("id", id)
                .param("workflowId", workflowId)
                .param("name", name)
                .param("scheduleType", scheduleType.name())
                .param("cronExpression", cronExpression, Types.VARCHAR)
                .param("zoneId", zoneId)
                .param("misfirePolicy", misfirePolicy.name())
                .param("inputPayload", jsonbCodec.toPgJsonb(inputPayload))
                .param("status", status.name())
                .param("nextFireAt", toTimestamp(nextFireAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("createdAt", Timestamp.from(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("updatedAt", Timestamp.from(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    public Optional<ScheduleView> findById(UUID scheduleId) {
        return jdbcClient.sql("""
                        SELECT id, workflow_id, name, schedule_type, cron_expression, zone_id,
                               misfire_policy, input_payload::text AS input_payload_text, status,
                               next_fire_at, last_fired_at, last_run_id, fire_count, created_at, updated_at
                        FROM workflow_schedules
                        WHERE id = :id
                        """)
                .param("id", scheduleId)
                .query((rs, rowNum) -> mapRow(rs))
                .optional();
    }

    public Optional<ScheduleView> lockById(UUID scheduleId) {
        return jdbcClient.sql("""
                        SELECT id, workflow_id, name, schedule_type, cron_expression, zone_id,
                               misfire_policy, input_payload::text AS input_payload_text, status,
                               next_fire_at, last_fired_at, last_run_id, fire_count, created_at, updated_at
                        FROM workflow_schedules
                        WHERE id = :id
                        FOR UPDATE
                        """)
                .param("id", scheduleId)
                .query((rs, rowNum) -> mapRow(rs))
                .optional();
    }

    public Optional<ScheduleView> lockDueByIdSkipLocked(UUID scheduleId) {
        return jdbcClient.sql("""
                        SELECT id, workflow_id, name, schedule_type, cron_expression, zone_id,
                               misfire_policy, input_payload::text AS input_payload_text, status,
                               next_fire_at, last_fired_at, last_run_id, fire_count, created_at, updated_at
                        FROM workflow_schedules
                        WHERE id = :id
                          AND status = 'ACTIVE'
                          AND next_fire_at IS NOT NULL
                          AND next_fire_at <= clock_timestamp()
                        FOR UPDATE SKIP LOCKED
                        """)
                .param("id", scheduleId)
                .query((rs, rowNum) -> mapRow(rs))
                .optional();
    }

    public List<ScheduleView> findRecentSchedules(int limit) {
        return jdbcClient.sql("""
                        SELECT id, workflow_id, name, schedule_type, cron_expression, zone_id,
                               misfire_policy, input_payload::text AS input_payload_text, status,
                               next_fire_at, last_fired_at, last_run_id, fire_count, created_at, updated_at
                        FROM workflow_schedules
                        ORDER BY created_at DESC
                        LIMIT :limit
                        """)
                .param("limit", limit)
                .query((rs, rowNum) -> mapRow(rs))
                .list();
    }

    public List<UUID> findDueScheduleIds(int batchSize) {
        return jdbcClient.sql("""
                        SELECT id
                        FROM workflow_schedules
                        WHERE status = 'ACTIVE'
                          AND next_fire_at IS NOT NULL
                          AND next_fire_at <= clock_timestamp()
                        ORDER BY next_fire_at ASC
                        LIMIT :batchSize
                        """)
                .param("batchSize", batchSize)
                .query(UUID.class)
                .list();
    }

    public void updateScheduleState(
            UUID scheduleId,
            ScheduleStatus status,
            Instant nextFireAt,
            Instant now
    ) {
        jdbcClient.sql("""
                        UPDATE workflow_schedules
                        SET status = :status,
                            next_fire_at = :nextFireAt,
                            updated_at = :updatedAt
                        WHERE id = :id
                        """)
                .param("status", status.name())
                .param("nextFireAt", toTimestamp(nextFireAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("updatedAt", Timestamp.from(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("id", scheduleId)
                .update();
    }

    public void markFired(
            UUID scheduleId,
            ScheduleStatus nextStatus,
            Instant nextFireAt,
            Instant firedAt,
            UUID runId
    ) {
        jdbcClient.sql("""
                        UPDATE workflow_schedules
                        SET status = :status,
                            next_fire_at = :nextFireAt,
                            last_fired_at = :lastFiredAt,
                            last_run_id = :lastRunId,
                            fire_count = fire_count + 1,
                            updated_at = :updatedAt
                        WHERE id = :id
                        """)
                .param("status", nextStatus.name())
                .param("nextFireAt", toTimestamp(nextFireAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("lastFiredAt", Timestamp.from(firedAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("lastRunId", runId)
                .param("updatedAt", Timestamp.from(firedAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("id", scheduleId)
                .update();
    }

    private ScheduleView mapRow(ResultSet rs) throws SQLException {
        return new ScheduleView(
                rs.getObject("id", UUID.class),
                rs.getObject("workflow_id", UUID.class),
                rs.getString("name"),
                ScheduleType.valueOf(rs.getString("schedule_type")),
                rs.getString("cron_expression"),
                rs.getString("zone_id"),
                MisfirePolicy.valueOf(rs.getString("misfire_policy")),
                jsonbCodec.readTree(rs.getString("input_payload_text")),
                ScheduleStatus.valueOf(rs.getString("status")),
                toInstant(rs.getTimestamp("next_fire_at")),
                toInstant(rs.getTimestamp("last_fired_at")),
                rs.getObject("last_run_id", UUID.class),
                rs.getLong("fire_count"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at"))
        );
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant != null ? Timestamp.from(instant) : null;
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp != null ? timestamp.toInstant() : null;
    }
}
