package com.sutra.api.outbox;

import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.OutboxStatus;
import com.sutra.core.eventsaudit.ExecutionEventView;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KafkaOutboxPublisherTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    @SuppressWarnings("unchecked")
    void publishesSerializedOutboxEnvelopeKeyedByRunId() {
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        when(kafkaTemplate.send(eq("sutra.execution.events"), argThat(key -> !key.isBlank()), argThat(body -> !body.isBlank())))
                .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        UUID runId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        ExecutionEventView event = new ExecutionEventView(
                1L,
                eventId,
                AggregateType.RUN,
                runId,
                runId,
                null,
                "RUN_STARTED",
                jsonMapper.createObjectNode().put("workflowName", "order-workflow"),
                Instant.parse("2026-12-09T12:00:00Z"),
                OutboxStatus.PENDING,
                null
        );

        KafkaOutboxPublisher publisher = new KafkaOutboxPublisher(
                kafkaTemplate, jsonMapper, "sutra.execution.events", Duration.ofSeconds(2));
        publisher.publish(event);

        verify(kafkaTemplate).send(
                eq("sutra.execution.events"),
                eq(runId.toString()),
                argThat(json -> json.contains(eventId.toString()) && json.contains("RUN_STARTED"))
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void propagatesFailureWhenKafkaSendFails() {
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        CompletableFuture<SendResult<String, String>> failedFuture = new CompletableFuture<>();
        failedFuture.completeExceptionally(new RuntimeException("broker down"));

        UUID aggId = UUID.randomUUID();
        when(kafkaTemplate.send(eq("sutra.events"), eq(aggId.toString()), argThat(body -> !body.isBlank())))
                .thenReturn(failedFuture);

        ExecutionEventView event = new ExecutionEventView(
                2L,
                UUID.randomUUID(),
                AggregateType.WORKFLOW,
                aggId,
                null,
                null,
                "WORKFLOW_REGISTERED",
                jsonMapper.createObjectNode(),
                Instant.now(),
                OutboxStatus.PENDING,
                null
        );

        KafkaOutboxPublisher publisher = new KafkaOutboxPublisher(
                kafkaTemplate, jsonMapper, "sutra.events", Duration.ofSeconds(1));

        assertThatThrownBy(() -> publisher.publish(event))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Failed to publish outbox event");
    }
}
