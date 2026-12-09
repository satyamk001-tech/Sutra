package com.sutra.core.eventsaudit;

/**
 * Public boundary facade for relaying recorded/pending execution events out of the transactional outbox.
 */
public interface OutboxRelayService {

    /**
     * Claims up to {@code batchSize} unpublished outbox events via {@code FOR UPDATE SKIP LOCKED},
     * dispatches them to registered {@link OutboxPublisher} beans, and marks succeeded rows {@code PUBLISHED}.
     */
    int relayPendingEvents(int batchSize);

    /**
     * Returns the count of execution events still awaiting outbox publication.
     */
    long countPendingOutboxEvents();
}
