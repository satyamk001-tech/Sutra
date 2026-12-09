package com.sutra.worker;

import com.sun.net.httpserver.HttpServer;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import com.sutra.core.taskengine.StartWorkflowRunCommand;
import com.sutra.core.taskengine.TaskView;
import com.sutra.core.taskengine.WorkflowRunService;
import com.sutra.core.taskengine.WorkflowRunView;
import com.sutra.core.workflow.RegisterWorkflowCommand;
import com.sutra.core.workflow.WorkflowCatalogService;
import com.sutra.core.workflow.WorkflowDefinitionView;
import com.sutra.core.workflow.WorkflowEdgeDefinition;
import com.sutra.core.workflow.WorkflowStepDefinition;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = SutraWorkerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.flyway.enabled=true",
                "spring.flyway.locations=classpath:db/migration",
                "sutra.worker.enabled=true",
                "sutra.worker.poll-interval=50ms",
                "sutra.worker.lease-heartbeat-interval=250ms",
                "sutra.worker.allow-private-network-webhooks=true"
        }
)
@Import(PostgresTestConfig.class)
class UtilityWorkflowE2EIT {

    @Autowired
    private WorkflowCatalogService workflowCatalogService;

    @Autowired
    private WorkflowRunService workflowRunService;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private JsonMapper jsonMapper;

    @AfterEach
    void cleanup() {
        jdbcClient.sql("DELETE FROM execution_events").update();
        jdbcClient.sql("DELETE FROM task_attempts").update();
        jdbcClient.sql("DELETE FROM task_dependencies").update();
        jdbcClient.sql("DELETE FROM tasks").update();
        jdbcClient.sql("DELETE FROM workflow_runs").update();
        jdbcClient.sql("DELETE FROM workers").update();
        jdbcClient.sql("DELETE FROM workflow_edges").update();
        jdbcClient.sql("DELETE FROM workflow_steps").update();
        jdbcClient.sql("DELETE FROM workflows").update();
    }

    @Test
    void executesCustomUtilityPipelineEchoDelayAndWebhookEndToEnd() throws IOException {
        AtomicReference<String> receivedBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/webhook", exchange -> {
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            receivedBody.set(new String(reqBytes, StandardCharsets.UTF_8));
            byte[] respBytes = "{\"delivered\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(202, respBytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(respBytes);
            }
        });
        server.start();

        try {
            int port = server.getAddress().getPort();
            WorkflowDefinitionView workflow = workflowCatalogService.registerWorkflow(new RegisterWorkflowCommand(
                    "utility-pipeline-e2e",
                    1,
                    "End-to-end built-in utility handlers",
                    List.of(
                            new WorkflowStepDefinition("ingest-echo", "Echo", "noop.echo", null, null),
                            new WorkflowStepDefinition("cooldown-wait", "Wait", "delay.wait", null, null),
                            new WorkflowStepDefinition("notify-webhook", "Webhook", "http.webhook", null, null)
                    ),
                    List.of(
                            new WorkflowEdgeDefinition("ingest-echo", "cooldown-wait"),
                            new WorkflowEdgeDefinition("cooldown-wait", "notify-webhook")
                    )
            ));

            WorkflowRunView started = workflowRunService.startRun(new StartWorkflowRunCommand(
                    workflow.id(),
                    "API",
                    "utility-e2e-1",
                    jsonMapper.createObjectNode()
                            .put("tenant", "e2e")
                            .put("durationMs", 20)
                            .put("url", "http://127.0.0.1:" + port + "/webhook")
            )).run();

            Awaitility.await()
                    .atMost(Duration.ofSeconds(15))
                    .pollInterval(Duration.ofMillis(100))
                    .untilAsserted(() -> {
                        WorkflowRunView current = workflowRunService.getRun(started.id());
                        assertThat(current.status()).isEqualTo(RunStatus.COMPLETED);
                    });

            WorkflowRunView completed = workflowRunService.getRun(started.id());
            assertThat(completed.tasks()).hasSize(3);
            assertThat(completed.tasks()).extracting(TaskView::status).containsOnly(TaskStatus.SUCCEEDED);

            TaskView webhookTask = completed.tasks().stream()
                    .filter(t -> "notify-webhook".equals(t.stepKey()))
                    .findFirst()
                    .orElseThrow();
            assertThat(webhookTask.outputPayload().path("statusCode").asInt()).isEqualTo(202);
            assertThat(webhookTask.outputPayload().path("responseBody").asString()).contains("delivered");
            assertThat(receivedBody.get()).contains("e2e");
        } finally {
            server.stop(0);
        }
    }
}
