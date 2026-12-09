CREATE INDEX IF NOT EXISTS idx_execution_events_outbox_pending
    ON execution_events (id ASC)
    WHERE outbox_status IN ('RECORDED', 'PENDING');
