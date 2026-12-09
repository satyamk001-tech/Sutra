package com.sutra.core.eventsaudit;

import java.util.List;
import java.util.UUID;

/**
 * Public boundary facade for relaying recorded/pending execution events out of the transactional outbox,
 * tracking dead-lettered events, and replaying DLQ items.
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

    default long countDeadLetterOutboxEvents() {
        return 0L;
    }

    default List<ExecutionEventView> listDeadLetterEvents(int limit) {
        return List.of();
    }

    default boolean replayDeadLetterEvent(UUID eventId) {
        return false;
    }
}
