CREATE INDEX idx_tasks_claimable
    ON tasks (next_attempt_at ASC NULLS FIRST, created_at ASC, id ASC)
    WHERE status IN ('READY', 'RETRY_SCHEDULED');

CREATE INDEX idx_tasks_lease_expiry
    ON tasks (lease_expires_at ASC)
    WHERE status = 'RUNNING';

CREATE INDEX idx_tasks_run_status
    ON tasks (run_id, status);

CREATE INDEX idx_task_deps_child
    ON task_dependencies (child_task_id)
    WHERE satisfied = FALSE;

CREATE INDEX idx_task_attempts_task
    ON task_attempts (task_id, attempt_number DESC);

CREATE INDEX idx_task_attempts_run
    ON task_attempts (run_id, started_at DESC);

CREATE INDEX idx_workers_liveness
    ON workers (status, last_heartbeat_at);

CREATE INDEX idx_execution_events_run
    ON execution_events (run_id, id ASC);

CREATE INDEX idx_execution_events_outbox
    ON execution_events (id ASC)
    WHERE outbox_status = 'PENDING';

CREATE UNIQUE INDEX uq_workflow_runs_idempotency
    ON workflow_runs (workflow_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

ALTER TABLE tasks SET (
    fillfactor = 70,
    autovacuum_vacuum_scale_factor = 0.02,
    autovacuum_vacuum_threshold = 500,
    autovacuum_analyze_scale_factor = 0.01
);
