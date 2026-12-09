package com.sutra.api.outbox;

import com.sutra.contracts.security.OutboundUrlValidator;
import com.sutra.core.eventsaudit.ExecutionEventView;
import com.sutra.core.eventsaudit.OutboxPublisher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Objects;

/**
 * Optional {@link OutboxPublisher} sink forwarding relayed execution events to a downstream HTTP webhook.
 */
@Component
@ConditionalOnProperty(prefix = "sutra.outbox.webhook", name = "enabled", havingValue = "true")
public class WebhookOutboxPublisher implements OutboxPublisher {

    private final URI targetUri;
    private final boolean allowPrivateNetwork;
    private final Duration timeout;
    private final JsonMapper jsonMapper;
    private final HttpClient httpClient;

    @Autowired
    public WebhookOutboxPublisher(
            @Value("${sutra.outbox.webhook.url:}") String rawUrl,
            @Value("${sutra.outbox.webhook.timeout:3s}") Duration timeout,
            @Value("${sutra.outbox.webhook.allow-private-network:false}") boolean allowPrivateNetwork,
            JsonMapper jsonMapper
    ) {
        this(
                rawUrl,
                timeout,
                allowPrivateNetwork,
                jsonMapper,
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(3))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build()
        );
    }

    WebhookOutboxPublisher(
            String rawUrl,
            Duration timeout,
            boolean allowPrivateNetwork,
            JsonMapper jsonMapper,
            HttpClient httpClient
    ) {
        this.allowPrivateNetwork = allowPrivateNetwork;
        this.targetUri = validateUri(rawUrl, allowPrivateNetwork);
        this.timeout = timeout != null && !timeout.isNegative() && !timeout.isZero()
                ? timeout
                : Duration.ofSeconds(3);
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper must not be null");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
    }

    @Override
    public void publish(ExecutionEventView event) {
        validateUri(targetUri.toString(), allowPrivateNetwork);
        ObjectNode body = jsonMapper.createObjectNode();
        body.put("eventId", event.eventId().toString());
        body.put("aggregateType", event.aggregateType().name());
        body.put("aggregateId", event.aggregateId().toString());
        if (event.runId() != null) {
            body.put("runId", event.runId().toString());
        }
        if (event.taskId() != null) {
            body.put("taskId", event.taskId().toString());
        }
        body.put("eventType", event.eventType());
        body.put("occurredAt", event.occurredAt().toString());
        body.set("payload", event.payload());

        HttpRequest request = HttpRequest.newBuilder(targetUri)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("X-Sutra-Event-Id", event.eventId().toString())
                .POST(HttpRequest.BodyPublishers.ofString(jsonMapper.writeValueAsString(body)))
                .build();

        try {
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() < 200 || response.statusCode() >= 400) {
                throw new IllegalStateException(
                        "Webhook outbox sink returned HTTP " + response.statusCode() + " from " + targetUri);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while delivering outbox webhook event", ex);
        } catch (IOException ex) {
            throw new IllegalStateException("I/O error delivering outbox webhook event to " + targetUri, ex);
        }
    }

    private static URI validateUri(String rawUrl, boolean allowPrivateNetwork) {
        try {
            return OutboundUrlValidator.validateHttpTarget(rawUrl, allowPrivateNetwork);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("sutra.outbox.webhook.url rejected: " + ex.getMessage(), ex);
        }
    }
}
