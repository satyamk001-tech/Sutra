package com.sutra.api.run;

import com.sutra.api.PostgresTestConfig;
import com.sutra.api.SutraApiApplication;
import com.sutra.api.workflow.WorkflowResponse;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = SutraApiApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "sutra.bootstrap.seed-order-workflow=false"
)
@Import(PostgresTestConfig.class)
class WorkflowRunApiIT {

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcClient jdbcClient;

    @AfterEach
    void cleanup() {
        jdbcClient.sql("DELETE FROM execution_events").update();
        jdbcClient.sql("DELETE FROM task_dependencies").update();
        jdbcClient.sql("DELETE FROM tasks").update();
        jdbcClient.sql("DELETE FROM workflow_runs").update();
        jdbcClient.sql("DELETE FROM workflow_edges").update();
        jdbcClient.sql("DELETE FROM workflow_steps").update();
        jdbcClient.sql("DELETE FROM workflows").update();
    }

    @Test
    void instantiatesRunWithIdempotencyDependenciesAndExecutionEvents() {
        RestClient client = RestClient.create("http://localhost:" + port);

        String workflowBody = """
                {
                  "name": "order-run-it",
                  "version": 1,
                  "steps": [
                    { "stepKey": "validate-payment", "name": "Validate Payment", "taskType": "payment.validate" },
                    { "stepKey": "reserve-inventory", "name": "Reserve Inventory", "taskType": "inventory.reserve" },
                    { "stepKey": "fraud-check", "name": "Fraud Check", "taskType": "fraud.check" },
                    { "stepKey": "arrange-shipment", "name": "Arrange Shipment", "taskType": "shipping.arrange" }
                  ],
                  "edges": [
                    { "fromStepKey": "validate-payment", "toStepKey": "reserve-inventory" },
                    { "fromStepKey": "validate-payment", "toStepKey": "fraud-check" },
                    { "fromStepKey": "reserve-inventory", "toStepKey": "arrange-shipment" },
                    { "fromStepKey": "fraud-check", "toStepKey": "arrange-shipment" }
                  ]
                }
                """;

        WorkflowResponse workflow = client.post()
                .uri("/api/workflows")
                .contentType(MediaType.APPLICATION_JSON)
                .body(workflowBody)
                .retrieve()
                .body(WorkflowResponse.class);
        assertThat(workflow).isNotNull();

        ResponseEntity<WorkflowRunResponse> firstStart = client.post()
                .uri("/api/workflows/{id}/runs", workflow.id())
                .header("Idempotency-Key", "order-42")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"inputPayload\": {\"orderId\": \"ord-42\"}}")
                .retrieve()
                .toEntity(WorkflowRunResponse.class);

        assertThat(firstStart.getStatusCode().value()).isEqualTo(201);
        WorkflowRunResponse run = firstStart.getBody();
        assertThat(run).isNotNull();
        assertThat(run.status()).isEqualTo(RunStatus.RUNNING);
        assertThat(run.tasks()).hasSize(4);
        assertThat(run.tasks())
                .filteredOn(t -> "validate-payment".equals(t.stepKey()))
                .singleElement()
                .satisfies(t -> assertThat(t.status()).isEqualTo(TaskStatus.READY));
        assertThat(run.tasks())
                .filteredOn(t -> "arrange-shipment".equals(t.stepKey()))
                .singleElement()
                .satisfies(t -> assertThat(t.remainingDependencies()).isEqualTo(2));

        ResponseEntity<WorkflowRunResponse> replay = client.post()
                .uri("/api/workflows/{id}/runs", workflow.id())
                .header("Idempotency-Key", "order-42")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"inputPayload\": {\"orderId\": \"ord-42\"}}")
                .retrieve()
                .toEntity(WorkflowRunResponse.class);

        assertThat(replay.getStatusCode().value()).isEqualTo(200);
        assertThat(replay.getBody()).isNotNull();
        assertThat(replay.getBody().id()).isEqualTo(run.id());

        List<ExecutionEventResponse> events = client.get()
                .uri("/api/runs/{runId}/events", run.id())
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
        assertThat(events).hasSize(5);
        assertThat(events.getFirst().eventType()).isEqualTo("RUN_STARTED");
    }
}
