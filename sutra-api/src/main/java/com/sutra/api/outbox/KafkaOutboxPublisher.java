package com.sutra.api.outbox;

import com.sutra.core.eventsaudit.ExecutionEventView;
import com.sutra.core.eventsaudit.OutboxPublisher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Optional {@link OutboxPublisher} sink publishing relayed execution events to an Apache Kafka topic.
 */
@Component
@ConditionalOnProperty(prefix = "sutra.outbox.kafka", name = "enabled", havingValue = "true")
public class KafkaOutboxPublisher implements OutboxPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final JsonMapper jsonMapper;
    private final String topic;
    private final Duration sendTimeout;

    @Autowired
    public KafkaOutboxPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            JsonMapper jsonMapper,
            @Value("${sutra.outbox.kafka.topic:sutra.execution.events}") String topic,
            @Value("${sutra.outbox.kafka.send-timeout:3s}") Duration sendTimeout
    ) {
        this.kafkaTemplate = Objects.requireNonNull(kafkaTemplate, "kafkaTemplate must not be null");
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper must not be null");
        if (topic == null || topic.isBlank()) {
            throw new IllegalStateException("sutra.outbox.kafka.topic must not be blank");
        }
        this.topic = topic.trim();
        this.sendTimeout = (sendTimeout != null && !sendTimeout.isZero() && !sendTimeout.isNegative())
                ? sendTimeout
                : Duration.ofSeconds(3);
    }

    @Override
    public void publish(ExecutionEventView event) {
        Objects.requireNonNull(event, "event must not be null");
        String partitionKey = event.runId() != null
                ? event.runId().toString()
                : event.aggregateId().toString();

        ObjectNode envelope = jsonMapper.createObjectNode();
        envelope.put("eventId", event.eventId().toString());
        envelope.put("aggregateType", event.aggregateType().name());
        envelope.put("aggregateId", event.aggregateId().toString());
        if (event.runId() != null) {
            envelope.put("runId", event.runId().toString());
        }
        if (event.taskId() != null) {
            envelope.put("taskId", event.taskId().toString());
        }
        envelope.put("eventType", event.eventType());
        envelope.put("occurredAt", event.occurredAt().toString());
        envelope.set("payload", event.payload());

        String serialized = jsonMapper.writeValueAsString(envelope);
        try {
            kafkaTemplate.send(topic, partitionKey, serialized)
                    .get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while publishing outbox event to Kafka topic " + topic, ex);
        } catch (Exception ex) {
            throw new IllegalStateException(
                    "Failed to publish outbox event " + event.eventId() + " to Kafka topic " + topic, ex);
        }
    }
}
