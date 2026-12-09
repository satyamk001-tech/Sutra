package com.sutra.core.eventsaudit;

import java.util.UUID;

/**
 * Guarantees at-most-once downstream processing per {@code (consumerGroup, eventId)} pair.
 */
public interface IdempotentEventConsumer {

    /**
     * Attempts to claim {@code eventId} for {@code consumerGroup}.
     *
     * @return {@code true} if this event has not been processed by {@code consumerGroup} yet; {@code false} if duplicate.
     */
    boolean markProcessedIfNew(String consumerGroup, UUID eventId);
}
