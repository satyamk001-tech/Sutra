package com.sutra.core.taskengine.internal;

import com.sutra.contracts.dto.ClaimedTask;
import com.sutra.contracts.model.BackoffStrategy;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import com.sutra.core.common.JsonbCodec;
import com.sutra.core.common.PgTimestamps;
import org.springframework.jdbc.core.SqlTypeValue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC persistence operations for atomic task claiming, fenced heartbeats, completion fan-in, and retries.
 */
@Repository
public class JdbcTaskDispatchDao {

    private final JdbcClient jdbcClient;
    private final JsonbCodec jsonbCodec;

    public JdbcTaskDispatchDao(JdbcClient jdbcClient, JsonbCodec jsonbCodec) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.jsonbCodec = Objects.requireNonNull(jsonbCodec, "jsonbCodec must not be null");
    }

    public Optional<ClaimedTask> claimNextTask(
            UUID workerId,
            List<String> supportedTaskTypes,
            Duration leaseDuration
    ) {
        if (supportedTaskTypes == null || supportedTaskTypes.isEmpty()) {
            return Optional.empty();
        }
        double leaseSeconds = Math.max(1.0, leaseDuration.toMillis() / 1000.0);

        return jdbcClient.sql("""
                        WITH candidate AS MATERIALIZED (
                            SELECT t.id
                            FROM tasks t
                            JOIN workflow_runs r ON r.id = t.run_id
                            WHERE t.status IN ('READY', 'RETRY_SCHEDULED')
                              AND (t.next_attempt_at IS NULL OR t.next_attempt_at <= clock_timestamp())
                              AND r.status = 'RUNNING'
                              AND t.task_type = ANY(:supportedTaskTypes)
                            ORDER BY t.next_attempt_at ASC NULLS FIRST, t.created_at ASC, t.id ASC
                            LIMIT 1
                            FOR NO KEY UPDATE OF t SKIP LOCKED
                        )
                        UPDATE tasks t
                        SET status = 'RUNNING',
                            attempt_count = t.attempt_count + 1,
                            fencing_token = t.fencing_token + 1,
                            claimed_by_worker_id = :workerId,
                            lease_expires_at = clock_timestamp() + (:leaseSeconds * INTERVAL '1 second'),
                            last_heartbeat_at = clock_timestamp(),
                            started_at = COALESCE(t.started_at, clock_timestamp()),
                            updated_at = clock_timestamp()
                        FROM candidate c,
                             workflow_runs r
                        WHERE t.id = c.id
                          AND r.id = t.run_id
                        RETURNING t.id,
                                  t.run_id,
                                  t.step_key,
                                  t.task_type,
                                  t.input_payload::text AS input_payload_text,
                                  t.attempt_count,
                                  t.max_attempts,
                                  t.fencing_token,
                                  t.lease_expires_at,
                                  t.timeout_seconds,
                                  r.tenant_id,
                                  r.traceparent
                        """)
                .param("supportedTaskTypes", textArrayParam(supportedTaskTypes))
                .param("workerId", workerId)
                .param("leaseSeconds", leaseSeconds)
                .query((rs, rowNum) -> new ClaimedTask(
                        rs.getObject("id", UUID.class),
                        rs.getObject("run_id", UUID.class),
                        rs.getString("step_key"),
                        rs.getString("task_type"),
                        rs.getString("input_payload_text"),
                        rs.getInt("attempt_count"),
                        rs.getInt("max_attempts"),
                        rs.getLong("fencing_token"),
                        rs.getTimestamp("lease_expires_at").toInstant(),
                        rs.getInt("timeout_seconds"),
                        rs.getString("tenant_id"),
                        rs.getString("traceparent")
                ))
                .optional();
    }

    public void insertTaskAttempt(
            UUID attemptId,
            UUID taskId,
            UUID runId,
            int attemptNumber,
            long fencingToken,
            UUID workerId
    ) {
        jdbcClient.sql("""
                        INSERT INTO task_attempts (
                            id,
                            task_id,
                            run_id,
                            attempt_number,
                            fencing_token,
                            worker_id,
                            status,
                            started_at
                        ) VALUES (
                            :id,
                            :taskId,
                            :runId,
                            :attemptNumber,
                            :fencingToken,
                            :workerId,
                            'RUNNING',
                            clock_timestamp()
                        )
                        """)
                .param("id", attemptId)
                .param("taskId", taskId)
                .param("runId", runId)
                .param("attemptNumber", attemptNumber)
                .param("fencingToken", fencingToken)
                .param("workerId", workerId)
                .update();
    }

    public Optional<RenewedLeaseRow> renewFencedLease(
            UUID taskId,
            UUID workerId,
            long fencingToken,
            Duration leaseDuration
    ) {
        double leaseSeconds = Math.max(1.0, leaseDuration.toMillis() / 1000.0);
        return jdbcClient.sql("""
                        UPDATE tasks
                        SET lease_expires_at = clock_timestamp() + (:leaseSeconds * INTERVAL '1 second'),
                            last_heartbeat_at = clock_timestamp(),
                            updated_at = clock_timestamp()
                        WHERE id = :taskId
                          AND status = 'RUNNING'
                          AND claimed_by_worker_id = :workerId
                          AND fencing_token = :fencingToken
                        RETURNING run_id, lease_expires_at
                        """)
                .param("leaseSeconds", leaseSeconds)
                .param("taskId", taskId)
                .param("workerId", workerId)
                .param("fencingToken", fencingToken)
                .query((rs, rowNum) -> new RenewedLeaseRow(
                        rs.getObject("run_id", UUID.class),
                        rs.getTimestamp("lease_expires_at").toInstant()
                ))
                .optional();
    }

    public Optional<RunStatus> findRunStatusByTaskId(UUID taskId) {
        return jdbcClient.sql("""
                        SELECT r.status
                        FROM tasks t
                        JOIN workflow_runs r ON r.id = t.run_id
                        WHERE t.id = :taskId
                        """)
                .param("taskId", taskId)
                .query((rs, rowNum) -> RunStatus.valueOf(rs.getString("status")))
                .optional();
    }

    public Optional<RunStatus> findRunStatus(UUID runId) {
        return jdbcClient.sql("""
                        SELECT status
                        FROM workflow_runs
                        WHERE id = :runId
                        """)
                .param("runId", runId)
                .query((rs, rowNum) -> RunStatus.valueOf(rs.getString("status")))
                .optional();
    }

    public RunStatus lockRunForUpdate(UUID runId) {
        return jdbcClient.sql("""
                        SELECT status
                        FROM workflow_runs
                        WHERE id = :runId
                        FOR UPDATE
                        """)
                .param("runId", runId)
                .query((rs, rowNum) -> RunStatus.valueOf(rs.getString("status")))
                .single();
    }

    public Optional<FencedTaskSnapshot> markTaskSucceededIfFenced(
            UUID taskId,
            UUID workerId,
            long fencingToken,
            JsonNode outputPayload
    ) {
        return jdbcClient.sql("""
                        UPDATE tasks
                        SET status = 'SUCCEEDED',
                            output_payload = :outputPayload,
                            claimed_by_worker_id = NULL,
                            lease_expires_at = NULL,
                            finished_at = clock_timestamp(),
                            updated_at = clock_timestamp()
                        WHERE id = :taskId
                          AND status = 'RUNNING'
                          AND claimed_by_worker_id = :workerId
                          AND fencing_token = :fencingToken
                        RETURNING id,
                                  run_id,
                                  step_key,
                                  attempt_count,
                                  max_attempts,
                                  backoff_strategy,
                                  backoff_seconds,
                                  backoff_multiplier,
                                  started_at,
                                  finished_at
                        """)
                .param("outputPayload", jsonbCodec.toPgJsonb(outputPayload))
                .param("taskId", taskId)
                .param("workerId", workerId)
                .param("fencingToken", fencingToken)
                .query((rs, rowNum) -> mapSnapshot(rs))
                .optional();
    }

    public Optional<FencedTaskSnapshot> lockFencedRunningTask(
            UUID taskId,
            UUID workerId,
            long fencingToken
    ) {
        return jdbcClient.sql("""
                        SELECT id,
                               run_id,
                               step_key,
                               attempt_count,
                               max_attempts,
                               backoff_strategy,
                               backoff_seconds,
                               backoff_multiplier,
                               started_at,
                               clock_timestamp() AS finished_at
                        FROM tasks
                        WHERE id = :taskId
                          AND status = 'RUNNING'
                          AND claimed_by_worker_id = :workerId
                          AND fencing_token = :fencingToken
                        FOR UPDATE
                        """)
                .param("taskId", taskId)
                .param("workerId", workerId)
                .param("fencingToken", fencingToken)
                .query((rs, rowNum) -> mapSnapshot(rs))
                .optional();
    }

    public void finishAttemptSucceeded(
            UUID taskId,
            long fencingToken,
            Instant finishedAt,
            Long durationMs,
            JsonNode outputPayload
    ) {
        jdbcClient.sql("""
                        UPDATE task_attempts
                        SET status = 'SUCCEEDED',
                            finished_at = :finishedAt,
                            duration_ms = :durationMs,
                            output_payload = :outputPayload
                        WHERE task_id = :taskId
                          AND fencing_token = :fencingToken
                        """)
                .param("finishedAt", PgTimestamps.toUtc(finishedAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("durationMs", durationMs, Types.BIGINT)
                .param("outputPayload", jsonbCodec.toPgJsonb(outputPayload))
                .param("taskId", taskId)
                .param("fencingToken", fencingToken)
                .update();
    }

    public void finishAttemptFailed(
            UUID taskId,
            long fencingToken,
            Instant finishedAt,
            Long durationMs,
            String errorMessage,
            String errorStacktrace
    ) {
        jdbcClient.sql("""
                        UPDATE task_attempts
                        SET status = 'FAILED',
                            finished_at = :finishedAt,
                            duration_ms = :durationMs,
                            error_message = :errorMessage,
                            error_stacktrace = :errorStacktrace
                        WHERE task_id = :taskId
                          AND fencing_token = :fencingToken
                        """)
                .param("finishedAt", PgTimestamps.toUtc(finishedAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("durationMs", durationMs, Types.BIGINT)
                .param("errorMessage", errorMessage, Types.VARCHAR)
                .param("errorStacktrace", errorStacktrace, Types.VARCHAR)
                .param("taskId", taskId)
                .param("fencingToken", fencingToken)
                .update();
    }

    public List<UUID> markOutgoingDependenciesSatisfied(UUID parentTaskId) {
        return jdbcClient.sql("""
                        UPDATE task_dependencies
                        SET satisfied = TRUE
                        WHERE parent_task_id = :parentTaskId
                          AND satisfied = FALSE
                        RETURNING child_task_id
                        """)
                .param("parentTaskId", parentTaskId)
                .query(UUID.class)
                .list();
    }

    public List<LockedChildTask> lockTasksInOrder(List<UUID> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql("""
                        SELECT id,
                               step_key,
                               task_type,
                               status,
                               input_payload::text AS input_payload_text,
                               remaining_dependencies
                        FROM tasks
                        WHERE id = ANY(:taskIds)
                        ORDER BY id ASC
                        FOR UPDATE
                        """)
                .param("taskIds", uuidArrayParam(taskIds))
                .query((rs, rowNum) -> new LockedChildTask(
                        rs.getObject("id", UUID.class),
                        rs.getString("step_key"),
                        rs.getString("task_type"),
                        TaskStatus.valueOf(rs.getString("status")),
                        jsonbCodec.readTree(rs.getString("input_payload_text")),
                        rs.getInt("remaining_dependencies")
                ))
                .list();
    }

    public Map<String, JsonNode> loadSatisfiedParentOutputs(UUID childTaskId) {
        Map<String, JsonNode> outputs = new LinkedHashMap<>();
        jdbcClient.sql("""
                        SELECT p.step_key,
                               p.output_payload::text AS output_payload_text
                        FROM task_dependencies d
                        JOIN tasks p ON p.id = d.parent_task_id
                        WHERE d.child_task_id = :childTaskId
                          AND d.satisfied = TRUE
                        ORDER BY p.step_key ASC
                        """)
                .param("childTaskId", childTaskId)
                .query((rs, rowNum) -> {
                    outputs.put(rs.getString("step_key"), jsonbCodec.readTree(rs.getString("output_payload_text")));
                    return null;
                })
                .list();
        return outputs;
    }

    public void updateChildRemainingDependencies(UUID childTaskId, int remainingDependencies) {
        jdbcClient.sql("""
                        UPDATE tasks
                        SET remaining_dependencies = :remainingDependencies,
                            updated_at = clock_timestamp()
                        WHERE id = :childTaskId
                        """)
                .param("remainingDependencies", remainingDependencies)
                .param("childTaskId", childTaskId)
                .update();
    }

    public void unlockChildTaskReady(UUID childTaskId, JsonNode mergedInputPayload) {
        jdbcClient.sql("""
                        UPDATE tasks
                        SET remaining_dependencies = 0,
                            status = 'READY',
                            input_payload = :inputPayload,
                            next_attempt_at = clock_timestamp(),
                            updated_at = clock_timestamp()
                        WHERE id = :childTaskId
                        """)
                .param("inputPayload", jsonbCodec.toPgJsonb(mergedInputPayload))
                .param("childTaskId", childTaskId)
                .update();
    }

    public void scheduleTaskRetry(UUID taskId, long delayMillis, String errorMessage) {
        double delaySeconds = Math.max(0.0, delayMillis / 1000.0);
        jdbcClient.sql("""
                        UPDATE tasks
                        SET status = 'RETRY_SCHEDULED',
                            next_attempt_at = clock_timestamp() + (:delaySeconds * INTERVAL '1 second'),
                            claimed_by_worker_id = NULL,
                            lease_expires_at = NULL,
                            last_error = :errorMessage,
                            updated_at = clock_timestamp()
                        WHERE id = :taskId
                        """)
                .param("delaySeconds", delaySeconds)
                .param("errorMessage", errorMessage, Types.VARCHAR)
                .param("taskId", taskId)
                .update();
    }

    public void markTaskTerminalFailed(UUID taskId, String errorMessage) {
        jdbcClient.sql("""
                        UPDATE tasks
                        SET status = 'FAILED',
                            claimed_by_worker_id = NULL,
                            lease_expires_at = NULL,
                            finished_at = clock_timestamp(),
                            last_error = :errorMessage,
                            updated_at = clock_timestamp()
                        WHERE id = :taskId
                        """)
                .param("errorMessage", errorMessage, Types.VARCHAR)
                .param("taskId", taskId)
                .update();
    }

    public List<LockedChildTask> lockEligibleDownstreamTasksForUpstreamFailure(UUID rootFailedTaskId) {
        return jdbcClient.sql("""
                        WITH RECURSIVE descendants AS (
                            SELECT d.child_task_id AS task_id
                            FROM task_dependencies d
                            WHERE d.parent_task_id = :rootFailedTaskId
                            UNION
                            SELECT d.child_task_id AS task_id
                            FROM task_dependencies d
                            JOIN descendants ds ON d.parent_task_id = ds.task_id
                        )
                        SELECT t.id,
                               t.step_key,
                               t.task_type,
                               t.status,
                               t.input_payload::text AS input_payload_text,
                               t.remaining_dependencies
                        FROM tasks t
                        JOIN descendants ds ON ds.task_id = t.id
                        WHERE t.status IN ('PENDING', 'READY', 'RETRY_SCHEDULED')
                        ORDER BY t.id ASC
                        FOR UPDATE
                        """)
                .param("rootFailedTaskId", rootFailedTaskId)
                .query((rs, rowNum) -> new LockedChildTask(
                        rs.getObject("id", UUID.class),
                        rs.getString("step_key"),
                        rs.getString("task_type"),
                        TaskStatus.valueOf(rs.getString("status")),
                        jsonbCodec.readTree(rs.getString("input_payload_text")),
                        rs.getInt("remaining_dependencies")
                ))
                .list();
    }

    public void markTasksUpstreamFailed(List<UUID> taskIds, String reason) {
        if (taskIds == null || taskIds.isEmpty()) {
            return;
        }
        jdbcClient.sql("""
                        UPDATE tasks
                        SET status = 'UPSTREAM_FAILED',
                            last_error = :reason,
                            finished_at = clock_timestamp(),
                            updated_at = clock_timestamp()
                        WHERE id = ANY(:taskIds)
                        """)
                .param("reason", reason, Types.VARCHAR)
                .param("taskIds", uuidArrayParam(taskIds))
                .update();
    }

    public long countNonSucceededOrCancelledTasks(UUID runId) {
        Long count = jdbcClient.sql("""
                        SELECT count(*)
                        FROM tasks
                        WHERE run_id = :runId
                          AND status NOT IN ('SUCCEEDED', 'CANCELLED')
                        """)
                .param("runId", runId)
                .query(Long.class)
                .single();
        return count != null ? count : 0L;
    }

    public long countActiveTasks(UUID runId) {
        Long count = jdbcClient.sql("""
                        SELECT count(*)
                        FROM tasks
                        WHERE run_id = :runId
                          AND status IN ('PENDING', 'READY', 'RUNNING', 'RETRY_SCHEDULED')
                        """)
                .param("runId", runId)
                .query(Long.class)
                .single();
        return count != null ? count : 0L;
    }

    public void markRunCompleted(UUID runId, JsonNode outputPayload) {
        jdbcClient.sql("""
                        UPDATE workflow_runs
                        SET status = 'COMPLETED',
                            output_payload = :outputPayload,
                            completed_at = clock_timestamp(),
                            version = version + 1
                        WHERE id = :runId
                          AND status = 'RUNNING'
                        """)
                .param("outputPayload", jsonbCodec.toPgJsonb(outputPayload))
                .param("runId", runId)
                .update();
    }

    public void markRunFailed(UUID runId, String failureReason) {
        jdbcClient.sql("""
                        UPDATE workflow_runs
                        SET status = 'FAILED',
                            failure_reason = :failureReason,
                            completed_at = clock_timestamp(),
                            version = version + 1
                        WHERE id = :runId
                          AND status = 'RUNNING'
                        """)
                .param("failureReason", failureReason, Types.VARCHAR)
                .param("runId", runId)
                .update();
    }

    public void markRunCancelled(UUID runId) {
        jdbcClient.sql("""
                        UPDATE workflow_runs
                        SET status = 'CANCELLED',
                            cancelled_at = clock_timestamp(),
                            version = version + 1
                        WHERE id = :runId
                          AND status IN ('RUNNING', 'CANCELLING')
                        """)
                .param("runId", runId)
                .update();
    }

    public List<ExpiredTaskCandidate> findExpiredRunningCandidates(int batchSize) {
        return jdbcClient.sql("""
                        SELECT id, run_id
                        FROM tasks
                        WHERE status = 'RUNNING'
                          AND lease_expires_at IS NOT NULL
                          AND lease_expires_at < clock_timestamp()
                        ORDER BY lease_expires_at ASC
                        LIMIT :batchSize
                        """)
                .param("batchSize", batchSize)
                .query((rs, rowNum) -> new ExpiredTaskCandidate(
                        rs.getObject("id", UUID.class),
                        rs.getObject("run_id", UUID.class)
                ))
                .list();
    }

    public Optional<FencedTaskSnapshot> lockExpiredRunningTask(UUID taskId) {
        return jdbcClient.sql("""
                        SELECT id,
                               run_id,
                               step_key,
                               attempt_count,
                               max_attempts,
                               backoff_strategy,
                               backoff_seconds,
                               backoff_multiplier,
                               started_at,
                               clock_timestamp() AS finished_at,
                               fencing_token
                        FROM tasks
                        WHERE id = :taskId
                          AND status = 'RUNNING'
                          AND lease_expires_at IS NOT NULL
                          AND lease_expires_at < clock_timestamp()
                        FOR UPDATE
                        """)
                .param("taskId", taskId)
                .query((rs, rowNum) -> new FencedTaskSnapshot(
                        rs.getObject("id", UUID.class),
                                rs.getObject("run_id", UUID.class),
                                rs.getString("step_key"),
                                rs.getInt("attempt_count"),
                                rs.getInt("max_attempts"),
                                BackoffStrategy.valueOf(rs.getString("backoff_strategy")),
                                rs.getInt("backoff_seconds"),
                                rs.getDouble("backoff_multiplier"),
                                rs.getTimestamp("started_at") != null ? rs.getTimestamp("started_at").toInstant() : null,
                                rs.getTimestamp("finished_at").toInstant(),
                                rs.getLong("fencing_token")
                ))
                .optional();
    }

    public void markAttemptTimedOut(UUID taskId, long fencingToken, Instant finishedAt, Long durationMs) {
        jdbcClient.sql("""
                        UPDATE task_attempts
                        SET status = 'TIMED_OUT',
                            finished_at = :finishedAt,
                            duration_ms = :durationMs,
                            error_message = 'Worker lease expired'
                        WHERE task_id = :taskId
                          AND fencing_token = :fencingToken
                          AND status = 'RUNNING'
                        """)
                .param("finishedAt", PgTimestamps.toUtc(finishedAt), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("durationMs", durationMs, Types.BIGINT)
                .param("taskId", taskId)
                .param("fencingToken", fencingToken)
                .update();
    }

    public Optional<UUID> findRunIdByTaskId(UUID taskId) {
        return jdbcClient.sql("""
                        SELECT run_id
                        FROM tasks
                        WHERE id = :taskId
                        """)
                .param("taskId", taskId)
                .query(UUID.class)
                .optional();
    }

    public List<LockedChildTask> lockAllTasksForRunInOrder(UUID runId) {
        return jdbcClient.sql("""
                        SELECT id,
                               step_key,
                               task_type,
                               status,
                               input_payload::text AS input_payload_text,
                               remaining_dependencies
                        FROM tasks
                        WHERE run_id = :runId
                        ORDER BY id ASC
                        FOR UPDATE
                        """)
                .param("runId", runId)
                .query((rs, rowNum) -> new LockedChildTask(
                        rs.getObject("id", UUID.class),
                        rs.getString("step_key"),
                        rs.getString("task_type"),
                        TaskStatus.valueOf(rs.getString("status")),
                        jsonbCodec.readTree(rs.getString("input_payload_text")),
                        rs.getInt("remaining_dependencies")
                ))
                .list();
    }

    public List<TaskDependencyEdge> findDependenciesForRun(UUID runId) {
        return jdbcClient.sql("""
                        SELECT parent_task_id, child_task_id
                        FROM task_dependencies
                        WHERE run_id = :runId
                        """)
                .param("runId", runId)
                .query((rs, rowNum) -> new TaskDependencyEdge(
                        rs.getObject("parent_task_id", UUID.class),
                        rs.getObject("child_task_id", UUID.class)
                ))
                .list();
    }

    public void resetFailedTaskForManualRetry(UUID taskId) {
        jdbcClient.sql("""
                        UPDATE tasks
                        SET status = 'READY',
                            max_attempts = GREATEST(max_attempts, attempt_count + 1),
                            claimed_by_worker_id = NULL,
                            lease_expires_at = NULL,
                            last_error = NULL,
                            finished_at = NULL,
                            next_attempt_at = clock_timestamp(),
                            updated_at = clock_timestamp()
                        WHERE id = :taskId
                        """)
                .param("taskId", taskId)
                .update();
    }

    public void revertTasksToPending(List<UUID> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return;
        }
        jdbcClient.sql("""
                        UPDATE tasks
                        SET status = 'PENDING',
                            last_error = NULL,
                            finished_at = NULL,
                            updated_at = clock_timestamp()
                        WHERE id = ANY(:taskIds)
                        """)
                .param("taskIds", uuidArrayParam(taskIds))
                .update();
    }

    public void reopenFailedRun(UUID runId) {
        jdbcClient.sql("""
                        UPDATE workflow_runs
                        SET status = 'RUNNING',
                            completed_at = NULL,
                            failure_reason = NULL,
                            version = version + 1
                        WHERE id = :runId
                          AND status = 'FAILED'
                        """)
                .param("runId", runId)
                .update();
    }

    public void cancelUnclaimedTasks(List<UUID> taskIds) {
        if (taskIds == null || taskIds.isEmpty()) {
            return;
        }
        jdbcClient.sql("""
                        UPDATE tasks
                        SET status = 'CANCELLED',
                            next_attempt_at = NULL,
                            finished_at = clock_timestamp(),
                            updated_at = clock_timestamp()
                        WHERE id = ANY(:taskIds)
                        """)
                .param("taskIds", uuidArrayParam(taskIds))
                .update();
    }

    public void markRunCancelling(UUID runId) {
        jdbcClient.sql("""
                        UPDATE workflow_runs
                        SET status = 'CANCELLING',
                            version = version + 1
                        WHERE id = :runId
                          AND status = 'RUNNING'
                        """)
                .param("runId", runId)
                .update();
    }

    private static FencedTaskSnapshot mapSnapshot(java.sql.ResultSet rs) throws SQLException {
        return new FencedTaskSnapshot(
                rs.getObject("id", UUID.class),
                rs.getObject("run_id", UUID.class),
                rs.getString("step_key"),
                rs.getInt("attempt_count"),
                rs.getInt("max_attempts"),
                BackoffStrategy.valueOf(rs.getString("backoff_strategy")),
                rs.getInt("backoff_seconds"),
                rs.getDouble("backoff_multiplier"),
                rs.getTimestamp("started_at") != null ? rs.getTimestamp("started_at").toInstant() : null,
                rs.getTimestamp("finished_at").toInstant(),
                0L
        );
    }

    private static SqlTypeValue textArrayParam(List<String> values) {
        String[] array = values.toArray(String[]::new);
        return new SqlTypeValue() {
            @Override
            public void setTypeValue(PreparedStatement ps, int paramIndex, int sqlType, String typeName)
                    throws SQLException {
                ps.setArray(paramIndex, ps.getConnection().createArrayOf("text", array));
            }
        };
    }

    private static SqlTypeValue uuidArrayParam(List<UUID> values) {
        UUID[] array = values.toArray(UUID[]::new);
        return new SqlTypeValue() {
            @Override
            public void setTypeValue(PreparedStatement ps, int paramIndex, int sqlType, String typeName)
                    throws SQLException {
                ps.setArray(paramIndex, ps.getConnection().createArrayOf("uuid", array));
            }
        };
    }

    public record RenewedLeaseRow(UUID runId, Instant leaseExpiresAt) {
    }

    public record ExpiredTaskCandidate(UUID taskId, UUID runId) {
    }

    public record TaskDependencyEdge(UUID parentTaskId, UUID childTaskId) {
    }

    public record FencedTaskSnapshot(
            UUID taskId,
            UUID runId,
            String stepKey,
            int attemptCount,
            int maxAttempts,
            BackoffStrategy backoffStrategy,
            int backoffSeconds,
            double backoffMultiplier,
            Instant startedAt,
            Instant finishedAt,
            long fencingToken
    ) {
        public FencedTaskSnapshot(
                UUID taskId,
                UUID runId,
                String stepKey,
                int attemptCount,
                int maxAttempts,
                BackoffStrategy backoffStrategy,
                int backoffSeconds,
                double backoffMultiplier,
                Instant startedAt,
                Instant finishedAt
        ) {
            this(taskId, runId, stepKey, attemptCount, maxAttempts, backoffStrategy,
                    backoffSeconds, backoffMultiplier, startedAt, finishedAt, 0L);
        }
    }

    public record LockedChildTask(
            UUID id,
            String stepKey,
            String taskType,
            TaskStatus status,
            JsonNode inputPayload,
            int remainingDependencies
    ) {
    }
}
