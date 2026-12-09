package com.sutra.core.eventsaudit.internal;

import com.sutra.core.eventsaudit.ExecutionEventView;
import com.sutra.core.eventsaudit.OutboxPublisher;
import com.sutra.core.eventsaudit.OutboxRelayService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Coordinates {@code FOR UPDATE SKIP LOCKED} transactional outbox claiming and sink delivery.
 */
@Service
public class OutboxRelayServiceImpl implements OutboxRelayService {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayServiceImpl.class);
    private static final int MAX_BATCH_SIZE = 500;

    private final JdbcOutboxDao outboxDao;
    private final List<OutboxPublisher> publishers;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    @Autowired
    public OutboxRelayServiceImpl(
            JdbcOutboxDao outboxDao,
            List<OutboxPublisher> publishers,
            TransactionTemplate transactionTemplate,
            Clock clock
    ) {
        this.outboxDao = Objects.requireNonNull(outboxDao, "outboxDao must not be null");
        this.publishers = publishers != null ? List.copyOf(publishers) : List.of();
        this.transactionTemplate = Objects.requireNonNull(
                transactionTemplate, "transactionTemplate must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public int relayPendingEvents(int batchSize) {
        int boundedLimit = Math.max(1, Math.min(batchSize, MAX_BATCH_SIZE));
        Integer publishedCount = transactionTemplate.execute(status -> {
            List<ExecutionEventView> batch = outboxDao.lockPendingBatch(boundedLimit);
            if (batch.isEmpty()) {
                return 0;
            }
            int succeeded = 0;
            Instant now = clock.instant();
            for (ExecutionEventView event : batch) {
                if (publishSafely(event)) {
                    outboxDao.markPublished(event.id(), now);
                    succeeded++;
                } else {
                    outboxDao.markPending(event.id());
                }
            }
            return succeeded;
        });
        return publishedCount != null ? publishedCount : 0;
    }

    @Override
    @Transactional(readOnly = true)
    public long countPendingOutboxEvents() {
        return outboxDao.countPending();
    }

    private boolean publishSafely(ExecutionEventView event) {
        for (OutboxPublisher publisher : publishers) {
            try {
                publisher.publish(event);
            } catch (RuntimeException ex) {
                log.warn("Outbox publisher {} failed for event id={} ({}): {}",
                        publisher.getClass().getSimpleName(), event.eventId(), event.eventType(), ex.getMessage());
                return false;
            }
        }
        return true;
    }
}
