package com.sutra.core.eventsaudit;

/**
 * Sink contract invoked by the transactional outbox relay for each unpublished execution event.
 */
public interface OutboxPublisher {

    void publish(ExecutionEventView event);
}
