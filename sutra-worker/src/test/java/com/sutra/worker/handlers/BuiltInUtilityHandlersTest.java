package com.sutra.worker.handlers;

import com.sun.net.httpserver.HttpServer;
import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskExecutionException;
import com.sutra.contracts.spi.TaskResult;
import com.sutra.worker.WorkerProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BuiltInUtilityHandlersTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void echoHandlerEchoesPayloadAndMetadata() {
        EchoTaskHandler handler = new EchoTaskHandler(jsonMapper);
        TaskContext context = ctx("step-echo", "noop.echo", "{\"tenant\":\"acme\",\"count\":3}");

        TaskResult result = handler.execute(context);

        assertThat(result.succeeded()).isTrue();
        JsonNode json = jsonMapper.readTree(result.outputPayloadJson());
        assertThat(json.path("status").asString()).isEqualTo("ECHOED");
        assertThat(json.path("stepKey").asString()).isEqualTo("step-echo");
        assertThat(json.path("echo").path("tenant").asString()).isEqualTo("acme");
    }

    @Test
    void delayHandlerWaitsBoundedDurationAndRejectsNegativeValues() {
        DelayTaskHandler handler = new DelayTaskHandler(jsonMapper);

        TaskResult ok = handler.execute(ctx("wait-1", "delay.wait", "{\"durationMs\":15}"));
        assertThat(ok.succeeded()).isTrue();
        assertThat(jsonMapper.readTree(ok.outputPayloadJson()).path("waitedMs").asLong()).isEqualTo(15L);

        assertThatThrownBy(() -> handler.execute(ctx("wait-bad", "delay.wait", "{\"durationMs\":-5}")))
                .isInstanceOf(TaskExecutionException.class)
                .satisfies(ex -> assertThat(((TaskExecutionException) ex).isRetryable()).isFalse());
    }

    @Test
    void webhookHandlerRejectsLoopbackByDefaultAndHandlesHttpStatusesWhenPermitted() throws IOException {
        WorkerProperties strictProps = new WorkerProperties();
        HttpWebhookTaskHandler strictHandler = new HttpWebhookTaskHandler(jsonMapper, strictProps);
        assertThatThrownBy(() -> strictHandler.execute(
                ctx("hook-ssrf", "http.webhook", "{\"url\":\"http://127.0.0.1:8080/hook\"}")))
                .isInstanceOf(TaskExecutionException.class)
                .satisfies(ex -> assertThat(((TaskExecutionException) ex).isRetryable()).isFalse());

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ok", exchange -> writeResponse(exchange, 200, "{\"accepted\":true}"));
        server.createContext("/bad", exchange -> writeResponse(exchange, 400, "{\"error\":\"bad payload\"}"));
        server.createContext("/unavailable", exchange -> writeResponse(exchange, 503, "busy"));
        server.start();
        try {
            int port = server.getAddress().getPort();
            WorkerProperties permissiveProps = new WorkerProperties();
            permissiveProps.setAllowPrivateNetworkWebhooks(true);
            HttpWebhookTaskHandler handler = new HttpWebhookTaskHandler(jsonMapper, permissiveProps);

            TaskResult success = handler.execute(ctx("hook-ok", "http.webhook",
                    "{\"url\":\"http://127.0.0.1:" + port + "/ok\",\"body\":{\"order\":\"123\"}}"));
            assertThat(success.succeeded()).isTrue();
            JsonNode out = jsonMapper.readTree(success.outputPayloadJson());
            assertThat(out.path("statusCode").asInt()).isEqualTo(200);
            assertThat(out.path("responseBody").asString()).contains("accepted");

            assertThatThrownBy(() -> handler.execute(ctx("hook-400", "http.webhook",
                    "{\"url\":\"http://127.0.0.1:" + port + "/bad\"}")))
                    .isInstanceOf(TaskExecutionException.class)
                    .satisfies(ex -> assertThat(((TaskExecutionException) ex).isRetryable()).isFalse());

            assertThatThrownBy(() -> handler.execute(ctx("hook-503", "http.webhook",
                    "{\"url\":\"http://127.0.0.1:" + port + "/unavailable\"}")))
                    .isInstanceOf(TaskExecutionException.class)
                    .satisfies(ex -> assertThat(((TaskExecutionException) ex).isRetryable()).isTrue());
        } finally {
            server.stop(0);
        }
    }

    private static void writeResponse(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static TaskContext ctx(String stepKey, String type, String input) {
        UUID runId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        return new TaskContext(runId, taskId, stepKey, type, 1, 1L, runId + ":" + taskId, input);
    }
}
