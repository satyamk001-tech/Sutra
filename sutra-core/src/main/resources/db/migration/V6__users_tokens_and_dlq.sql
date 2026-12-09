CREATE TABLE IF NOT EXISTS users (
    id                    UUID PRIMARY KEY,
    username              VARCHAR(120) NOT NULL UNIQUE,
    password_hash         VARCHAR(255) NOT NULL,
    role                  VARCHAR(32) NOT NULL DEFAULT 'VIEWER',
    tenant_id             VARCHAR(120) NOT NULL DEFAULT 'default',
    enabled               BOOLEAN NOT NULL DEFAULT TRUE,
    failed_login_attempts INT NOT NULL DEFAULT 0,
    locked_until          TIMESTAMPTZ,
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_users_role CHECK (role IN ('ADMIN', 'OPERATOR', 'VIEWER')),
    CONSTRAINT chk_users_failed_attempts CHECK (failed_login_attempts >= 0)
);

CREATE TABLE IF NOT EXISTS refresh_tokens (
    id                   UUID PRIMARY KEY,
    user_id              UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash           VARCHAR(128) NOT NULL UNIQUE,
    expires_at           TIMESTAMPTZ NOT NULL,
    revoked_at           TIMESTAMPTZ,
    replaced_by_token_id UUID REFERENCES refresh_tokens(id),
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_refresh_tokens_user
    ON refresh_tokens (user_id, expires_at DESC)
    WHERE revoked_at IS NULL;

ALTER TABLE execution_events
    ADD COLUMN IF NOT EXISTS retry_count INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS last_error TEXT;

ALTER TABLE execution_events
    DROP CONSTRAINT IF EXISTS chk_execution_events_outbox;

ALTER TABLE execution_events
    ADD CONSTRAINT chk_execution_events_outbox CHECK (
        outbox_status IN ('RECORDED', 'PENDING', 'PUBLISHED', 'DEAD_LETTERED')
    );

CREATE INDEX IF NOT EXISTS idx_execution_events_dlq
    ON execution_events (id DESC)
    WHERE outbox_status = 'DEAD_LETTERED';

ALTER TABLE workflow_schedules
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(120) NOT NULL DEFAULT 'default';

CREATE INDEX IF NOT EXISTS idx_workflow_schedules_tenant
    ON workflow_schedules (tenant_id, created_at DESC);
