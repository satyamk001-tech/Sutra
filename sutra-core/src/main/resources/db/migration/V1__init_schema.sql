CREATE TABLE workflows (
    id          UUID PRIMARY KEY,
    name        VARCHAR(150) NOT NULL,
    version     INT NOT NULL DEFAULT 1,
    description TEXT,
    status      VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_workflows_name_version UNIQUE (name, version),
    CONSTRAINT chk_workflows_version CHECK (version >= 1),
    CONSTRAINT chk_workflows_status CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);

CREATE TABLE workflow_steps (
    id                 UUID PRIMARY KEY,
    workflow_id        UUID NOT NULL REFERENCES workflows(id) ON DELETE CASCADE,
    step_key           VARCHAR(120) NOT NULL,
    name               VARCHAR(200) NOT NULL,
    task_type          VARCHAR(120) NOT NULL,
    default_config     JSONB NOT NULL DEFAULT '{}'::jsonb,
    max_attempts       INT NOT NULL DEFAULT 3,
    backoff_strategy   VARCHAR(24) NOT NULL DEFAULT 'EXPONENTIAL',
    backoff_seconds    INT NOT NULL DEFAULT 5,
    backoff_multiplier DOUBLE PRECISION NOT NULL DEFAULT 2.0,
    timeout_seconds    INT NOT NULL DEFAULT 300,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_workflow_steps_key UNIQUE (workflow_id, step_key),
    CONSTRAINT chk_workflow_steps_strategy CHECK (backoff_strategy IN ('FIXED', 'EXPONENTIAL')),
    CONSTRAINT chk_workflow_steps_policy CHECK (
        max_attempts >= 1
        AND backoff_seconds >= 0
        AND backoff_multiplier >= 1.0
        AND timeout_seconds >= 1
    )
);

CREATE TABLE workflow_edges (
    id           UUID PRIMARY KEY,
    workflow_id  UUID NOT NULL REFERENCES workflows(id) ON DELETE CASCADE,
    from_step_id UUID NOT NULL REFERENCES workflow_steps(id) ON DELETE CASCADE,
    to_step_id   UUID NOT NULL REFERENCES workflow_steps(id) ON DELETE CASCADE,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_workflow_edges UNIQUE (workflow_id, from_step_id, to_step_id),
    CONSTRAINT chk_workflow_edges_no_self_loop CHECK (from_step_id <> to_step_id)
);

CREATE TABLE workers (
    id                   UUID PRIMARY KEY,
    worker_name          VARCHAR(150) NOT NULL,
    host                 VARCHAR(255),
    supported_task_types JSONB NOT NULL DEFAULT '[]'::jsonb,
    max_concurrency      INT NOT NULL DEFAULT 4,
    status               VARCHAR(32) NOT NULL,
    registered_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_heartbeat_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    stopped_at           TIMESTAMPTZ,
    metadata             JSONB NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT chk_workers_status CHECK (status IN ('ACTIVE', 'DRAINING', 'DEAD', 'STOPPED')),
    CONSTRAINT chk_workers_concurrency CHECK (max_concurrency >= 1)
);

CREATE TABLE workflow_runs (
    id              UUID PRIMARY KEY,
    workflow_id     UUID NOT NULL REFERENCES workflows(id),
    status          VARCHAR(32) NOT NULL,
    trigger_type    VARCHAR(32) NOT NULL DEFAULT 'API',
    idempotency_key VARCHAR(150),
    input_payload   JSONB NOT NULL DEFAULT '{}'::jsonb,
    output_payload  JSONB,
    failure_reason  TEXT,
    version         BIGINT NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at      TIMESTAMPTZ,
    completed_at    TIMESTAMPTZ,
    cancelled_at    TIMESTAMPTZ,
    CONSTRAINT chk_workflow_runs_status CHECK (
        status IN ('CREATED', 'RUNNING', 'CANCELLING', 'CANCELLED', 'COMPLETED', 'FAILED')
    )
);

CREATE TABLE tasks (
    id                     UUID PRIMARY KEY,
    run_id                 UUID NOT NULL REFERENCES workflow_runs(id) ON DELETE CASCADE,
    step_id                UUID NOT NULL REFERENCES workflow_steps(id),
    step_key               VARCHAR(120) NOT NULL,
    task_type              VARCHAR(120) NOT NULL,
    status                 VARCHAR(32) NOT NULL,
    input_payload          JSONB NOT NULL DEFAULT '{}'::jsonb,
    output_payload         JSONB,
    attempt_count          INT NOT NULL DEFAULT 0,
    max_attempts           INT NOT NULL DEFAULT 3,
    backoff_strategy       VARCHAR(24) NOT NULL DEFAULT 'EXPONENTIAL',
    backoff_seconds        INT NOT NULL DEFAULT 5,
    backoff_multiplier     DOUBLE PRECISION NOT NULL DEFAULT 2.0,
    timeout_seconds        INT NOT NULL DEFAULT 300,
    remaining_dependencies INT NOT NULL DEFAULT 0,
    fencing_token          BIGINT NOT NULL DEFAULT 0,
    claimed_by_worker_id   UUID REFERENCES workers(id),
    lease_expires_at       TIMESTAMPTZ,
    last_heartbeat_at      TIMESTAMPTZ,
    next_attempt_at        TIMESTAMPTZ,
    last_error             TEXT,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at             TIMESTAMPTZ,
    finished_at            TIMESTAMPTZ,
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_tasks_run_step UNIQUE (run_id, step_id),
    CONSTRAINT uq_tasks_run_step_key UNIQUE (run_id, step_key),
    CONSTRAINT chk_tasks_status CHECK (
        status IN (
            'PENDING',
            'READY',
            'RUNNING',
            'RETRY_SCHEDULED',
            'SUCCEEDED',
            'FAILED',
            'UPSTREAM_FAILED',
            'CANCELLED'
        )
    ),
    CONSTRAINT chk_tasks_strategy CHECK (backoff_strategy IN ('FIXED', 'EXPONENTIAL')),
    CONSTRAINT chk_tasks_counters CHECK (
        attempt_count >= 0
        AND max_attempts >= 1
        AND backoff_seconds >= 0
        AND backoff_multiplier >= 1.0
        AND timeout_seconds >= 1
        AND remaining_dependencies >= 0
        AND fencing_token >= 0
    )
);

CREATE TABLE task_dependencies (
    run_id         UUID NOT NULL REFERENCES workflow_runs(id) ON DELETE CASCADE,
    parent_task_id UUID NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    child_task_id  UUID NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    satisfied      BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (parent_task_id, child_task_id),
    CONSTRAINT chk_task_deps_no_self_loop CHECK (parent_task_id <> child_task_id)
);

CREATE TABLE task_attempts (
    id               UUID PRIMARY KEY,
    task_id          UUID NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    run_id           UUID NOT NULL REFERENCES workflow_runs(id) ON DELETE CASCADE,
    attempt_number   INT NOT NULL,
    fencing_token    BIGINT NOT NULL,
    worker_id        UUID REFERENCES workers(id),
    status           VARCHAR(32) NOT NULL,
    started_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at      TIMESTAMPTZ,
    duration_ms      BIGINT,
    output_payload   JSONB,
    error_message    TEXT,
    error_stacktrace TEXT,
    CONSTRAINT uq_task_attempts_num UNIQUE (task_id, attempt_number),
    CONSTRAINT uq_task_attempts_token UNIQUE (task_id, fencing_token),
    CONSTRAINT chk_task_attempts_status CHECK (
        status IN ('RUNNING', 'SUCCEEDED', 'FAILED', 'TIMED_OUT', 'CANCELLED')
    ),
    CONSTRAINT chk_task_attempts_counters CHECK (
        attempt_number >= 1
        AND fencing_token >= 1
    )
);

CREATE TABLE execution_events (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id       UUID NOT NULL UNIQUE,
    aggregate_type VARCHAR(32) NOT NULL,
    aggregate_id   UUID NOT NULL,
    run_id         UUID,
    task_id        UUID,
    event_type     VARCHAR(64) NOT NULL,
    payload        JSONB NOT NULL DEFAULT '{}'::jsonb,
    occurred_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    outbox_status  VARCHAR(24) NOT NULL DEFAULT 'RECORDED',
    published_at   TIMESTAMPTZ,
    CONSTRAINT chk_execution_events_aggregate CHECK (
        aggregate_type IN ('WORKFLOW', 'RUN', 'TASK', 'WORKER')
    ),
    CONSTRAINT chk_execution_events_outbox CHECK (
        outbox_status IN ('RECORDED', 'PENDING', 'PUBLISHED')
    )
);
