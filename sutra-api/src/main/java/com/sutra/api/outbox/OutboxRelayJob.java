package com.sutra.api.outbox;

import com.sutra.core.eventsaudit.OutboxRelayService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Periodically claims and relays pending {@code execution_events} rows out of the transactional outbox.
 */
@Component
@ConditionalOnBean(OutboxRelayService.class)
@ConditionalOnProperty(prefix = "sutra.outbox", name = "enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelayJob {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayJob.class);

    private final OutboxRelayService outboxRelayService;
    private final int batchSize;

    public OutboxRelayJob(
            OutboxRelayService outboxRelayService,
            @Value("${sutra.outbox.batch-size:50}") int batchSize
    ) {
        this.outboxRelayService = Objects.requireNonNull(
                outboxRelayService, "outboxRelayService must not be null");
        this.batchSize = Math.max(1, batchSize);
    }

    @Scheduled(fixedDelayString = "${sutra.outbox.poll-interval:1s}")
    public void relayPendingEvents() {
        int relayed = outboxRelayService.relayPendingEvents(batchSize);
        if (relayed > 0) {
            log.debug("Relayed {} execution event(s) from transactional outbox", relayed);
        }
    }
}
