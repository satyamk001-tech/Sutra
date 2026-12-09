CREATE TABLE workflow_schedules (
    id              UUID PRIMARY KEY,
    workflow_id     UUID NOT NULL REFERENCES workflows(id),
    name            VARCHAR(150) NOT NULL,
    schedule_type   VARCHAR(24) NOT NULL,
    cron_expression VARCHAR(120),
    zone_id         VARCHAR(64) NOT NULL DEFAULT 'UTC',
    misfire_policy  VARCHAR(24) NOT NULL DEFAULT 'SKIP',
    input_payload   JSONB NOT NULL DEFAULT '{}'::jsonb,
    status          VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    next_fire_at    TIMESTAMPTZ,
    last_fired_at   TIMESTAMPTZ,
    last_run_id     UUID REFERENCES workflow_runs(id),
    fire_count      BIGINT NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_workflow_schedules_type CHECK (schedule_type IN ('ONCE', 'DELAYED', 'CRON')),
    CONSTRAINT chk_workflow_schedules_misfire CHECK (misfire_policy IN ('FIRE_NOW', 'SKIP')),
    CONSTRAINT chk_workflow_schedules_status CHECK (status IN ('ACTIVE', 'PAUSED', 'COMPLETED')),
    CONSTRAINT chk_workflow_schedules_fire_count CHECK (fire_count >= 0)
);

CREATE INDEX idx_workflow_schedules_due
    ON workflow_schedules (next_fire_at ASC)
    WHERE status = 'ACTIVE' AND next_fire_at IS NOT NULL;
