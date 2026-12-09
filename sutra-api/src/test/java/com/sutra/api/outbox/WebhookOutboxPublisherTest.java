package com.sutra.api.outbox;

import com.sun.net.httpserver.HttpServer;
import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.OutboxStatus;
import com.sutra.core.eventsaudit.ExecutionEventView;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookOutboxPublisherTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void rejectsLoopbackByDefaultAndPublishesSignedEventPayloadWhenAllowed() throws IOException {
        assertThatThrownBy(() -> new WebhookOutboxPublisher(
                "http://127.0.0.1:9999/events",
                Duration.ofSeconds(2),
                false,
                jsonMapper
        )).isInstanceOf(IllegalStateException.class);

        AtomicReference<String> eventHeader = new AtomicReference<>();
        AtomicReference<String> receivedBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/events", exchange -> {
            eventHeader.set(exchange.getRequestHeaders().getFirst("X-Sutra-Event-Id"));
            receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] resp = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(202, resp.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(resp);
            }
        });
        server.createContext("/fail", exchange -> {
            exchange.sendResponseHeaders(502, -1);
            exchange.close();
        });
        server.start();

        try {
            int port = server.getAddress().getPort();
            UUID eventId = UUID.randomUUID();
            ExecutionEventView event = new ExecutionEventView(
                    1L,
                    eventId,
                    AggregateType.RUN,
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    null,
                    "RUN_COMPLETED",
                    jsonMapper.createObjectNode().put("status", "COMPLETED"),
                    Instant.parse("2026-12-09T11:00:00Z"),
                    OutboxStatus.RECORDED,
                    null
            );

            WebhookOutboxPublisher okPublisher = new WebhookOutboxPublisher(
                    "http://127.0.0.1:" + port + "/events",
                    Duration.ofSeconds(2),
                    true,
                    jsonMapper
            );
            okPublisher.publish(event);
            assertThat(eventHeader.get()).isEqualTo(eventId.toString());
            assertThat(receivedBody.get()).contains("RUN_COMPLETED");

            WebhookOutboxPublisher failingPublisher = new WebhookOutboxPublisher(
                    "http://127.0.0.1:" + port + "/fail",
                    Duration.ofSeconds(2),
                    true,
                    jsonMapper
            );
            assertThatThrownBy(() -> failingPublisher.publish(event))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("502");
        } finally {
            server.stop(0);
        }
    }
}
