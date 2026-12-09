package com.sutra.contracts.model;

/**
 * Canonical aggregate root categories recorded in execution audit events.
 */
public enum AggregateType {
    WORKFLOW,
    RUN,
    TASK,
    WORKER
}
