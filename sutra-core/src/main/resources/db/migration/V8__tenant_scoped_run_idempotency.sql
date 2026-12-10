-- Scope run Idempotency-Key uniqueness per tenant to prevent cross-tenant collisions or runId leaks
DROP INDEX IF EXISTS uq_workflow_runs_idempotency;

CREATE UNIQUE INDEX IF NOT EXISTS uq_workflow_runs_idempotency
    ON workflow_runs (tenant_id, workflow_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;
