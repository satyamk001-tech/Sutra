ALTER TABLE workflow_steps
    ADD COLUMN IF NOT EXISTS compensation_task_type VARCHAR(120);

ALTER TABLE workflow_runs
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(120) NOT NULL DEFAULT 'default',
    ADD COLUMN IF NOT EXISTS traceparent VARCHAR(128);

CREATE INDEX IF NOT EXISTS idx_workflow_runs_tenant_created
    ON workflow_runs (tenant_id, created_at DESC);

CREATE TABLE IF NOT EXISTS processed_outbox_events (
    consumer_group VARCHAR(120) NOT NULL,
    event_id       UUID NOT NULL,
    processed_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer_group, event_id)
);
