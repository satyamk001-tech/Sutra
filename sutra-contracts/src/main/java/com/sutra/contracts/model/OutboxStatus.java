package com.sutra.contracts.model;

/**
 * Outbox relay lifecycle states for persisted execution audit events.
 */
public enum OutboxStatus {
    RECORDED,
    PENDING,
    PUBLISHED,
    DEAD_LETTERED
}
