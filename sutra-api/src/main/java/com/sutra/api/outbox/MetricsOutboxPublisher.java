package com.sutra.api.outbox;

import com.sutra.core.eventsaudit.ExecutionEventView;
import com.sutra.core.eventsaudit.OutboxPublisher;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Records Prometheus delivery counters whenever execution events are relayed from the outbox.
 */
@Component
@ConditionalOnBean(MeterRegistry.class)
public class MetricsOutboxPublisher implements OutboxPublisher {

    private final MeterRegistry meterRegistry;

    public MetricsOutboxPublisher(MeterRegistry meterRegistry) {
        this.meterRegistry = Objects.requireNonNull(meterRegistry, "meterRegistry must not be null");
    }

    @Override
    public void publish(ExecutionEventView event) {
        Counter.builder("sutra.outbox.events.published")
                .tag("aggregateType", event.aggregateType().name())
                .tag("eventType", event.eventType())
                .description("Total execution events published from the transactional outbox")
                .register(meterRegistry)
                .increment();
    }
}
