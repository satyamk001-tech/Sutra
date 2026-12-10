package com.sutra.core.taskengine.internal;

import com.sutra.contracts.model.AttemptStatus;
import com.sutra.contracts.model.BackoffStrategy;
import com.sutra.contracts.model.RetryPolicy;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import com.sutra.core.common.JsonbCodec;
import com.sutra.core.common.PgTimestamps;
import com.sutra.core.taskengine.TaskAttemptView;
import com.sutra.core.taskengine.TaskView;
import com.sutra.core.taskengine.WorkflowRunView;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC persistence gateway for {@code workflow_runs}, {@code tasks}, and {@code task_dependencies}.
 */
@Repository
public class JdbcWorkflowRunDao {

    private final JdbcClient jdbcClient;
    private final JsonbCodec jsonbCodec;

    public JdbcWorkflowRunDao(JdbcClient jdbcClient, JsonbCodec jsonbCodec) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient must not be null");
        this.jsonbCodec = Objects.requireNonNull(jsonbCodec, "jsonbCodec must not be null");
    }

    public void insertRun(
            UUID runId,
            UUID workflowId,
            RunStatus status,
            String triggerType,
            String idempotencyKey,
            JsonNode inputPayload,
            Instant now
    ) {
        insertRun(runId, workflowId, status, triggerType, idempotencyKey, inputPayload, now, "default", null);
    }

    public void insertRun(
            UUID runId,
            UUID workflowId,
            RunStatus status,
            String triggerType,
            String idempotencyKey,
            JsonNode inputPayload,
            Instant now,
            String tenantId,
            String traceparent
    ) {
        jdbcClient.sql("""
                        INSERT INTO workflow_runs (
                            id,
                            workflow_id,
                            status,
                            trigger_type,
                            idempotency_key,
                            input_payload,
                            version,
                            created_at,
                            started_at,
                            tenant_id,
                            traceparent
                        ) VALUES (
                            :id,
                            :workflowId,
                            :status,
                            :triggerType,
                            :idempotencyKey,
                            :inputPayload,
                            0,
                            :createdAt,
                            :startedAt,
                            :tenantId,
                            :traceparent
                        )
                        """)
                .param("id", runId)
                .param("workflowId", workflowId)
                .param("status", status.name())
                .param("triggerType", triggerType)
                .param("idempotencyKey", idempotencyKey, Types.VARCHAR)
                .param("inputPayload", jsonbCodec.toPgJsonb(inputPayload))
                .param("createdAt", PgTimestamps.toUtc(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("startedAt", PgTimestamps.toUtc(now), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("tenantId", tenantId != null && !tenantId.isBlank() ? tenantId : "default")
                .param("traceparent", traceparent, Types.VARCHAR)
                .update();
    }

    public void insertTasks(List<TaskInsertRow> tasks) {
        for (TaskInsertRow task : tasks) {
            jdbcClient.sql("""
                            INSERT INTO tasks (
                                id,
                                run_id,
                                step_id,
                                step_key,
                                task_type,
                                status,
                                input_payload,
                                attempt_count,
                                max_attempts,
                                backoff_strategy,
                                backoff_seconds,
                                backoff_multiplier,
                                timeout_seconds,
                                remaining_dependencies,
                                fencing_token,
                                next_attempt_at,
                                created_at,
                                updated_at
                            ) VALUES (
                                :id,
                                :runId,
                                :stepId,
                                :stepKey,
                                :taskType,
                                :status,
                                :inputPayload,
                                0,
                                :maxAttempts,
                                :backoffStrategy,
                                :backoffSeconds,
                                :backoffMultiplier,
                                :timeoutSeconds,
                                :remainingDependencies,
                                0,
                                :nextAttemptAt,
                                :createdAt,
                                :updatedAt
                            )
                            """)
                    .param("id", task.id())
                    .param("runId", task.runId())
                    .param("stepId", task.stepId())
                    .param("stepKey", task.stepKey())
                    .param("taskType", task.taskType())
                    .param("status", task.status().name())
                    .param("inputPayload", jsonbCodec.toPgJsonb(task.inputPayload()))
                    .param("maxAttempts", task.retryPolicy().maxAttempts())
                    .param("backoffStrategy", task.retryPolicy().backoffStrategy().name())
                    .param("backoffSeconds", task.retryPolicy().backoffSeconds())
                    .param("backoffMultiplier", task.retryPolicy().backoffMultiplier())
                    .param("timeoutSeconds", task.retryPolicy().timeoutSeconds())
                    .param("remainingDependencies", task.remainingDependencies())
                    .param(
                            "nextAttemptAt",
                            PgTimestamps.toUtc(task.nextAttemptAt()),
                            Types.TIMESTAMP_WITH_TIMEZONE
                    )
                    .param("createdAt", PgTimestamps.toUtc(task.now()), Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("updatedAt", PgTimestamps.toUtc(task.now()), Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
        }
    }

    public void insertDependencies(List<TaskDependencyInsertRow> dependencies) {
        for (TaskDependencyInsertRow dep : dependencies) {
            jdbcClient.sql("""
                            INSERT INTO task_dependencies (
                                run_id,
                                parent_task_id,
                                child_task_id,
                                satisfied
                            ) VALUES (
                                :runId,
                                :parentTaskId,
                                :childTaskId,
                                FALSE
                            )
                            """)
                    .param("runId", dep.runId())
                    .param("parentTaskId", dep.parentTaskId())
                    .param("childTaskId", dep.childTaskId())
                    .update();
        }
    }

    public List<WorkflowRunView> findRecentRuns(int limit) {
        return findRecentRuns(limit, null, null);
    }

    public List<WorkflowRunView> findRecentRuns(int limit, RunStatus status, UUID workflowId) {
        return findRecentRuns(limit, status, workflowId, null);
    }

    public List<WorkflowRunView> findRecentRuns(int limit, RunStatus status, UUID workflowId, String tenantId) {
        return findRecentRunsPage(0, limit, status, workflowId, tenantId);
    }

    public List<WorkflowRunView> findRecentRunsPage(
            int page,
            int size,
            RunStatus status,
            UUID workflowId,
            String tenantId
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 100));
        int offset = safePage * safeSize;
        StringBuilder sql = new StringBuilder("""
                        SELECT id,
                               workflow_id,
                               status,
                               trigger_type,
                               idempotency_key,
                               input_payload::text AS input_payload_text,
                               output_payload::text AS output_payload_text,
                               failure_reason,
                               version,
                               created_at,
                               started_at,
                               completed_at,
                               cancelled_at,
                               tenant_id,
                               traceparent
                        FROM workflow_runs
                        WHERE 1 = 1
                        """);
        if (status != null) {
            sql.append("\nAND status = :status");
        }
        if (workflowId != null) {
            sql.append("\nAND workflow_id = :workflowId");
        }
        if (tenantId != null && !tenantId.isBlank()) {
            sql.append("\nAND tenant_id = :tenantId");
        }
        sql.append("\nORDER BY created_at DESC\nLIMIT :limit OFFSET :offset");

        JdbcClient.StatementSpec spec = jdbcClient.sql(sql.toString())
                .param("limit", safeSize)
                .param("offset", offset);
        if (status != null) {
            spec = spec.param("status", status.name());
        }
        if (workflowId != null) {
            spec = spec.param("workflowId", workflowId);
        }
        if (tenantId != null && !tenantId.isBlank()) {
            spec = spec.param("tenantId", tenantId);
        }

        return spec
                .query((rs, rowNum) -> mapRunRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("workflow_id", UUID.class),
                        RunStatus.valueOf(rs.getString("status")),
                        rs.getString("trigger_type"),
                        rs.getString("idempotency_key"),
                        jsonbCodec.readTree(rs.getString("input_payload_text")),
                        rs.getString("output_payload_text") != null
                                ? jsonbCodec.readTree(rs.getString("output_payload_text"))
                                : null,
                        rs.getString("failure_reason"),
                        rs.getLong("version"),
                        toInstant(rs.getTimestamp("created_at")),
                        toInstant(rs.getTimestamp("started_at")),
                        toInstant(rs.getTimestamp("completed_at")),
                        toInstant(rs.getTimestamp("cancelled_at")),
                        findTasksByRunId(rs.getObject("id", UUID.class)),
                        rs.getString("tenant_id"),
                        rs.getString("traceparent")
                ))
                .list();
    }

    public long countRuns(RunStatus status, UUID workflowId, String tenantId) {
        StringBuilder sql = new StringBuilder("SELECT count(*) FROM workflow_runs WHERE 1 = 1");
        if (status != null) {
            sql.append(" AND status = :status");
        }
        if (workflowId != null) {
            sql.append(" AND workflow_id = :workflowId");
        }
        if (tenantId != null && !tenantId.isBlank()) {
            sql.append(" AND tenant_id = :tenantId");
        }
        JdbcClient.StatementSpec spec = jdbcClient.sql(sql.toString());
        if (status != null) {
            spec = spec.param("status", status.name());
        }
        if (workflowId != null) {
            spec = spec.param("workflowId", workflowId);
        }
        if (tenantId != null && !tenantId.isBlank()) {
            spec = spec.param("tenantId", tenantId);
        }
        Long count = spec.query(Long.class).single();
        return count != null ? count : 0L;
    }

    public List<TaskView> findDeadLetterTasks(int page, int size, String tenantId) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 100));
        StringBuilder sql = new StringBuilder("""
                        SELECT t.id, t.run_id, t.step_id, t.step_key, t.task_type, t.status,
                               t.input_payload::text AS input_payload_text,
                               t.output_payload::text AS output_payload_text,
                               t.attempt_count, t.max_attempts, t.backoff_strategy, t.backoff_seconds,
                               t.backoff_multiplier, t.timeout_seconds, t.remaining_dependencies, t.fencing_token,
                               t.claimed_by_worker_id, t.lease_expires_at, t.last_heartbeat_at, t.next_attempt_at,
                               t.last_error, t.created_at, t.started_at, t.finished_at, t.updated_at
                        FROM tasks t
                        JOIN workflow_runs r ON r.id = t.run_id
                        WHERE t.status = 'FAILED'
                        """);
        if (tenantId != null && !tenantId.isBlank()) {
            sql.append("\nAND r.tenant_id = :tenantId");
        }
        sql.append("\nORDER BY t.finished_at DESC NULLS LAST, t.updated_at DESC\nLIMIT :limit OFFSET :offset");
        JdbcClient.StatementSpec spec = jdbcClient.sql(sql.toString())
                .param("limit", safeSize)
                .param("offset", safePage * safeSize);
        if (tenantId != null && !tenantId.isBlank()) {
            spec = spec.param("tenantId", tenantId);
        }
        return spec.query((rs, rowNum) -> mapTaskRow(rs, List.of())).list();
    }

    public long countDeadLetterTasks(String tenantId) {
        StringBuilder sql = new StringBuilder("""
                        SELECT count(*)
                        FROM tasks t
                        JOIN workflow_runs r ON r.id = t.run_id
                        WHERE t.status = 'FAILED'
                        """);
        if (tenantId != null && !tenantId.isBlank()) {
            sql.append(" AND r.tenant_id = :tenantId");
        }
        JdbcClient.StatementSpec spec = jdbcClient.sql(sql.toString());
        if (tenantId != null && !tenantId.isBlank()) {
            spec = spec.param("tenantId", tenantId);
        }
        Long count = spec.query(Long.class).single();
        return count != null ? count : 0L;
    }

    public Optional<WorkflowRunView> findRunById(UUID runId) {
        return jdbcClient.sql("""
                        SELECT id,
                               workflow_id,
                               status,
                               trigger_type,
                               idempotency_key,
                               input_payload::text AS input_payload_text,
                               output_payload::text AS output_payload_text,
                               failure_reason,
                               version,
                               created_at,
                               started_at,
                               completed_at,
                               cancelled_at,
                               tenant_id,
                               traceparent
                        FROM workflow_runs
                        WHERE id = :runId
                        """)
                .param("runId", runId)
                .query((rs, rowNum) -> mapRunRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("workflow_id", UUID.class),
                        RunStatus.valueOf(rs.getString("status")),
                        rs.getString("trigger_type"),
                        rs.getString("idempotency_key"),
                        jsonbCodec.readTree(rs.getString("input_payload_text")),
                        rs.getString("output_payload_text") != null
                                ? jsonbCodec.readTree(rs.getString("output_payload_text"))
                                : null,
                        rs.getString("failure_reason"),
                        rs.getLong("version"),
                        toInstant(rs.getTimestamp("created_at")),
                        toInstant(rs.getTimestamp("started_at")),
                        toInstant(rs.getTimestamp("completed_at")),
                        toInstant(rs.getTimestamp("cancelled_at")),
                        findTasksByRunId(rs.getObject("id", UUID.class)),
                        rs.getString("tenant_id"),
                        rs.getString("traceparent")
                ))
                .optional();
    }

    public Optional<WorkflowRunView> findRunByWorkflowAndIdempotencyKey(UUID workflowId, String idempotencyKey) {
        return findRunByWorkflowAndIdempotencyKey("default", workflowId, idempotencyKey);
    }

    public Optional<WorkflowRunView> findRunByWorkflowAndIdempotencyKey(
            String tenantId,
            UUID workflowId,
            String idempotencyKey
    ) {
        String effectiveTenant = (tenantId == null || tenantId.isBlank()) ? "default" : tenantId;
        return jdbcClient.sql("""
                        SELECT id,
                               workflow_id,
                               status,
                               trigger_type,
                               idempotency_key,
                               input_payload::text AS input_payload_text,
                               output_payload::text AS output_payload_text,
                               failure_reason,
                               version,
                               created_at,
                               started_at,
                               completed_at,
                               cancelled_at,
                               tenant_id,
                               traceparent
                        FROM workflow_runs
                        WHERE tenant_id = :tenantId
                          AND workflow_id = :workflowId
                          AND idempotency_key = :idempotencyKey
                        """)
                .param("tenantId", effectiveTenant)
                .param("workflowId", workflowId)
                .param("idempotencyKey", idempotencyKey)
                .query((rs, rowNum) -> mapRunRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("workflow_id", UUID.class),
                        RunStatus.valueOf(rs.getString("status")),
                        rs.getString("trigger_type"),
                        rs.getString("idempotency_key"),
                        jsonbCodec.readTree(rs.getString("input_payload_text")),
                        rs.getString("output_payload_text") != null
                                ? jsonbCodec.readTree(rs.getString("output_payload_text"))
                                : null,
                        rs.getString("failure_reason"),
                        rs.getLong("version"),
                        toInstant(rs.getTimestamp("created_at")),
                        toInstant(rs.getTimestamp("started_at")),
                        toInstant(rs.getTimestamp("completed_at")),
                        toInstant(rs.getTimestamp("cancelled_at")),
                        findTasksByRunId(rs.getObject("id", UUID.class)),
                        rs.getString("tenant_id"),
                        rs.getString("traceparent")
                ))
                .optional();
    }

    public Optional<WorkflowRunView> findRunByTriggerAndIdempotencyKey(String triggerType, String idempotencyKey) {
        return jdbcClient.sql("""
                        SELECT id,
                               workflow_id,
                               status,
                               trigger_type,
                               idempotency_key,
                               input_payload::text AS input_payload_text,
                               output_payload::text AS output_payload_text,
                               failure_reason,
                               version,
                               created_at,
                               started_at,
                               completed_at,
                               cancelled_at,
                               tenant_id,
                               traceparent
                        FROM workflow_runs
                        WHERE trigger_type = :triggerType
                          AND idempotency_key = :idempotencyKey
                        ORDER BY created_at DESC
                        LIMIT 1
                        """)
                .param("triggerType", triggerType)
                .param("idempotencyKey", idempotencyKey)
                .query((rs, rowNum) -> mapRunRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("workflow_id", UUID.class),
                        RunStatus.valueOf(rs.getString("status")),
                        rs.getString("trigger_type"),
                        rs.getString("idempotency_key"),
                        jsonbCodec.readTree(rs.getString("input_payload_text")),
                        rs.getString("output_payload_text") != null
                                ? jsonbCodec.readTree(rs.getString("output_payload_text"))
                                : null,
                        rs.getString("failure_reason"),
                        rs.getLong("version"),
                        toInstant(rs.getTimestamp("created_at")),
                        toInstant(rs.getTimestamp("started_at")),
                        toInstant(rs.getTimestamp("completed_at")),
                        toInstant(rs.getTimestamp("cancelled_at")),
                        findTasksByRunId(rs.getObject("id", UUID.class)),
                        rs.getString("tenant_id"),
                        rs.getString("traceparent")
                ))
                .optional();
    }

    public Optional<TaskView> findTaskById(UUID taskId) {
        List<TaskAttemptView> attempts = findAttemptsByTaskId(taskId);
        return jdbcClient.sql("""
                        SELECT id,
                               run_id,
                               step_id,
                               step_key,
                               task_type,
                               status,
                               input_payload::text AS input_payload_text,
                               output_payload::text AS output_payload_text,
                               attempt_count,
                               max_attempts,
                               backoff_strategy,
                               backoff_seconds,
                               backoff_multiplier,
                               timeout_seconds,
                               remaining_dependencies,
                               fencing_token,
                               claimed_by_worker_id,
                               lease_expires_at,
                               last_heartbeat_at,
                               next_attempt_at,
                               last_error,
                               created_at,
                               started_at,
                               finished_at,
                               updated_at
                        FROM tasks
                        WHERE id = :taskId
                        """)
                .param("taskId", taskId)
                .query((rs, rowNum) -> mapTaskRow(rs, attempts))
                .optional();
    }

    public List<TaskView> findTasksByRunId(UUID runId) {
        Map<UUID, List<TaskAttemptView>> attemptsByTask = new LinkedHashMap<>();
        for (TaskAttemptView attempt : findAttemptsByRunId(runId)) {
            attemptsByTask.computeIfAbsent(attempt.taskId(), ignored -> new ArrayList<>()).add(attempt);
        }
        return jdbcClient.sql("""
                        SELECT id,
                               run_id,
                               step_id,
                               step_key,
                               task_type,
                               status,
                               input_payload::text AS input_payload_text,
                               output_payload::text AS output_payload_text,
                               attempt_count,
                               max_attempts,
                               backoff_strategy,
                               backoff_seconds,
                               backoff_multiplier,
                               timeout_seconds,
                               remaining_dependencies,
                               fencing_token,
                               claimed_by_worker_id,
                               lease_expires_at,
                               last_heartbeat_at,
                               next_attempt_at,
                               last_error,
                               created_at,
                               started_at,
                               finished_at,
                               updated_at
                        FROM tasks
                        WHERE run_id = :runId
                        ORDER BY created_at ASC, step_key ASC
                        """)
                .param("runId", runId)
                .query((rs, rowNum) -> {
                    UUID taskId = rs.getObject("id", UUID.class);
                    return mapTaskRow(rs, attemptsByTask.getOrDefault(taskId, List.of()));
                })
                .list();
    }

    private List<TaskAttemptView> findAttemptsByRunId(UUID runId) {
        return jdbcClient.sql("""
                        SELECT id,
                               task_id,
                               run_id,
                               attempt_number,
                               fencing_token,
                               worker_id,
                               status,
                               started_at,
                               finished_at,
                               duration_ms,
                               error_message
                        FROM task_attempts
                        WHERE run_id = :runId
                        ORDER BY attempt_number ASC
                        """)
                .param("runId", runId)
                .query((rs, rowNum) -> mapAttemptRow(rs))
                .list();
    }

    private List<TaskAttemptView> findAttemptsByTaskId(UUID taskId) {
        return jdbcClient.sql("""
                        SELECT id,
                               task_id,
                               run_id,
                               attempt_number,
                               fencing_token,
                               worker_id,
                               status,
                               started_at,
                               finished_at,
                               duration_ms,
                               error_message
                        FROM task_attempts
                        WHERE task_id = :taskId
                        ORDER BY attempt_number ASC
                        """)
                .param("taskId", taskId)
                .query((rs, rowNum) -> mapAttemptRow(rs))
                .list();
    }

    private static TaskAttemptView mapAttemptRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        long durationRaw = rs.getLong("duration_ms");
        Long durationMs = rs.wasNull() ? null : durationRaw;
        return new TaskAttemptView(
                rs.getObject("id", UUID.class),
                rs.getObject("task_id", UUID.class),
                rs.getObject("run_id", UUID.class),
                rs.getInt("attempt_number"),
                rs.getLong("fencing_token"),
                rs.getObject("worker_id", UUID.class),
                AttemptStatus.valueOf(rs.getString("status")),
                toInstant(rs.getTimestamp("started_at")),
                toInstant(rs.getTimestamp("finished_at")),
                durationMs,
                rs.getString("error_message")
        );
    }

    private TaskView mapTaskRow(java.sql.ResultSet rs, List<TaskAttemptView> attempts)
            throws java.sql.SQLException {
        return new TaskView(
                rs.getObject("id", UUID.class),
                rs.getObject("run_id", UUID.class),
                rs.getObject("step_id", UUID.class),
                rs.getString("step_key"),
                rs.getString("task_type"),
                TaskStatus.valueOf(rs.getString("status")),
                jsonbCodec.readTree(rs.getString("input_payload_text")),
                rs.getString("output_payload_text") != null
                        ? jsonbCodec.readTree(rs.getString("output_payload_text"))
                        : null,
                rs.getInt("attempt_count"),
                new RetryPolicy(
                        rs.getInt("max_attempts"),
                        BackoffStrategy.valueOf(rs.getString("backoff_strategy")),
                        rs.getInt("backoff_seconds"),
                        rs.getDouble("backoff_multiplier"),
                        rs.getInt("timeout_seconds")
                ),
                rs.getInt("remaining_dependencies"),
                rs.getLong("fencing_token"),
                rs.getObject("claimed_by_worker_id", UUID.class),
                toInstant(rs.getTimestamp("lease_expires_at")),
                toInstant(rs.getTimestamp("last_heartbeat_at")),
                toInstant(rs.getTimestamp("next_attempt_at")),
                rs.getString("last_error"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("started_at")),
                toInstant(rs.getTimestamp("finished_at")),
                toInstant(rs.getTimestamp("updated_at")),
                attempts
        );
    }

    private WorkflowRunView mapRunRow(
            UUID id,
            UUID workflowId,
            RunStatus status,
            String triggerType,
            String idempotencyKey,
            JsonNode inputPayload,
            JsonNode outputPayload,
            String failureReason,
            long version,
            Instant createdAt,
            Instant startedAt,
            Instant completedAt,
            Instant cancelledAt,
            List<TaskView> tasks,
            String tenantId,
            String traceparent
    ) {
        return new WorkflowRunView(
                id,
                workflowId,
                status,
                triggerType,
                idempotencyKey,
                inputPayload,
                outputPayload,
                failureReason,
                version,
                createdAt,
                startedAt,
                completedAt,
                cancelledAt,
                tasks,
                tenantId,
                traceparent
        );
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp != null ? timestamp.toInstant() : null;
    }

    public record TaskInsertRow(
            UUID id,
            UUID runId,
            UUID stepId,
            String stepKey,
            String taskType,
            TaskStatus status,
            JsonNode inputPayload,
            RetryPolicy retryPolicy,
            int remainingDependencies,
            Instant nextAttemptAt,
            Instant now
    ) {
    }

    public record TaskDependencyInsertRow(
            UUID runId,
            UUID parentTaskId,
            UUID childTaskId
    ) {
    }
}
