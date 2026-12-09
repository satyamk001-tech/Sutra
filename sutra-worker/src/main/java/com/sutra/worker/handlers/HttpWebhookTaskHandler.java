package com.sutra.worker.handlers;

import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskExecutionException;
import com.sutra.contracts.spi.TaskHandler;
import com.sutra.contracts.spi.TaskResult;
import com.sutra.worker.WorkerProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

/**
 * Built-in {@code http.webhook} handler that dispatches outbound HTTP callbacks with SSRF guards and retry classification.
 */
@Component
public class HttpWebhookTaskHandler implements TaskHandler {

    private static final int MAX_BODY_CHARS = 2048;
    private static final long MIN_TIMEOUT_MS = 100L;
    private static final long MAX_TIMEOUT_MS = 30_000L;

    private final JsonMapper jsonMapper;
    private final OrderHandlerSupport support;
    private final WorkerProperties properties;
    private final HttpClient httpClient;

    @Autowired
    public HttpWebhookTaskHandler(JsonMapper jsonMapper, WorkerProperties properties) {
        this(
                jsonMapper,
                properties,
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(3))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build()
        );
    }

    HttpWebhookTaskHandler(JsonMapper jsonMapper, WorkerProperties properties, HttpClient httpClient) {
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper must not be null");
        this.support = new OrderHandlerSupport(jsonMapper);
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
    }

    @Override
    public String taskType() {
        return "http.webhook";
    }

    @Override
    public TaskResult execute(TaskContext context) {
        JsonNode input = support.parseInput(context);
        support.applySimulatedDelayAndFaults(context, input);

        URI uri = parseAndValidateUri(input.path("url").asString(""));
        String method = normalizeMethod(input.path("method").asString("POST"));
        long timeoutMs = resolveTimeoutMs(input);

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Accept", "application/json")
                .header("X-Sutra-Idempotency-Key", context.idempotencyKey());

        JsonNode headersNode = input.path("headers");
        if (headersNode.isObject()) {
            headersNode.properties().forEach(entry -> {
                String key = entry.getKey();
                if (key != null && !key.isBlank() && !isRestrictedHeader(key)) {
                    requestBuilder.header(key, entry.getValue().asString(""));
                }
            });
        }

        if ("POST".equals(method) || "PUT".equals(method)) {
            JsonNode bodyNode = input.has("body") ? input.path("body") : input;
            String bodyJson = jsonMapper.writeValueAsString(bodyNode);
            requestBuilder.header("Content-Type", "application/json");
            requestBuilder.method(method, HttpRequest.BodyPublishers.ofString(bodyJson));
        } else {
            requestBuilder.method(method, HttpRequest.BodyPublishers.noBody());
        }

        HttpResponse<String> response;
        try {
            response = httpClient.send(requestBuilder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new TaskExecutionException("http.webhook request interrupted", ex, true);
        } catch (IOException ex) {
            throw new TaskExecutionException("http.webhook I/O error calling " + uri + ": " + ex.getMessage(), ex, true);
        }

        int statusCode = response.statusCode();
        String truncatedBody = truncate(response.body());
        if (statusCode >= 200 && statusCode < 400) {
            ObjectNode out = support.createObject();
            out.put("statusCode", statusCode);
            out.put("method", method);
            out.put("url", uri.toString());
            out.put("responseBody", truncatedBody);
            return TaskResult.success(support.toJson(out));
        }

        boolean retryable = statusCode == 408 || statusCode == 429 || statusCode >= 500;
        throw new TaskExecutionException(
                "http.webhook returned HTTP " + statusCode + " from " + uri + ": " + truncatedBody,
                retryable
        );
    }

    private URI parseAndValidateUri(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new TaskExecutionException("http.webhook requires a non-blank 'url' field", false);
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            throw new TaskExecutionException("Invalid http.webhook URL: " + rawUrl, ex, false);
        }

        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new TaskExecutionException("http.webhook only supports http and https URLs", false);
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new TaskExecutionException("http.webhook URL is missing a valid host", false);
        }

        if (!properties.isAllowPrivateNetworkWebhooks()) {
            try {
                for (InetAddress address : InetAddress.getAllByName(host)) {
                    if (address.isAnyLocalAddress()
                            || address.isLoopbackAddress()
                            || address.isLinkLocalAddress()
                            || address.isSiteLocalAddress()
                            || address.isMulticastAddress()) {
                        throw new TaskExecutionException(
                                "http.webhook blocked private/loopback target host: " + host,
                                false
                        );
                    }
                }
            } catch (UnknownHostException ex) {
                throw new TaskExecutionException("http.webhook could not resolve host: " + host, ex, false);
            }
        }
        return uri;
    }

    private long resolveTimeoutMs(JsonNode input) {
        long defaultMs = properties.getWebhookTimeout() != null
                ? properties.getWebhookTimeout().toMillis()
                : 5_000L;
        long requested = input.has("timeoutMs") ? input.path("timeoutMs").asLong(defaultMs) : defaultMs;
        return Math.max(MIN_TIMEOUT_MS, Math.min(MAX_TIMEOUT_MS, requested));
    }

    private static String normalizeMethod(String rawMethod) {
        String normalized = rawMethod == null || rawMethod.isBlank()
                ? "POST"
                : rawMethod.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "GET", "POST", "PUT", "DELETE" -> normalized;
            default -> throw new TaskExecutionException("Unsupported http.webhook method: " + normalized, false);
        };
    }

    private static boolean isRestrictedHeader(String headerName) {
        String lower = headerName.toLowerCase(Locale.ROOT);
        return "host".equals(lower) || "content-length".equals(lower) || "connection".equals(lower);
    }

    private static String truncate(String body) {
        if (body == null) {
            return "";
        }
        return body.length() <= MAX_BODY_CHARS ? body : body.substring(0, MAX_BODY_CHARS);
    }
}
