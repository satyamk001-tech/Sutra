-- Tenant-scoped workflow run pagination and status filter indexes
CREATE INDEX IF NOT EXISTS idx_workflow_runs_tenant_created
    ON workflow_runs (tenant_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_workflow_runs_tenant_status_created
    ON workflow_runs (tenant_id, status, created_at DESC);

-- Fast lookup for terminal dead-letter tasks
CREATE INDEX IF NOT EXISTS idx_tasks_dead_letter
    ON tasks (updated_at DESC, run_id)
    WHERE status = 'FAILED';

-- Conditionally grant DML-only privileges when optional least-privilege roles are provisioned
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sutra_app') THEN
        GRANT USAGE ON SCHEMA public TO sutra_app;
        GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO sutra_app;
        GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO sutra_app;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sutra_worker') THEN
        GRANT USAGE ON SCHEMA public TO sutra_worker;
        GRANT SELECT, INSERT, UPDATE ON workflows, workflow_runs, tasks, task_dependencies, task_attempts, workers, execution_events TO sutra_worker;
        GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO sutra_worker;
    END IF;
END
$$;
