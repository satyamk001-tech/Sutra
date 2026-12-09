package com.sutra.worker;

import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import com.sutra.core.eventsaudit.ExecutionAuditQueryService;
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

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = SutraWorkerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.flyway.enabled=true",
                "spring.flyway.locations=classpath:db/migration",
                "sutra.worker.enabled=true",
                "sutra.worker.poll-interval=50ms",
                "sutra.worker.lease-heartbeat-interval=250ms"
        }
)
@Import(PostgresTestConfig.class)
class OrderWorkflowE2EIT {

    @Autowired
    private WorkflowCatalogService workflowCatalogService;

    @Autowired
    private WorkflowRunService workflowRunService;

    @Autowired
    private ExecutionAuditQueryService executionAuditQueryService;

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
        jdbcClient.sql("DELETE FROM workflow_edges").update();
        jdbcClient.sql("DELETE FROM workflow_steps").update();
        jdbcClient.sql("DELETE FROM workflows").update();
    }

    @Test
    void executesFullOrderWorkflowEndToEndViaLiveWorkerPollingLoop() {
        WorkflowDefinitionView orderWorkflow = workflowCatalogService.registerWorkflow(new RegisterWorkflowCommand(
                "order-workflow-e2e",
                1,
                "Full 5-step Order Workflow E2E",
                List.of(
                        new WorkflowStepDefinition("validate-payment", "Validate Payment", "payment.validate", null, null),
                        new WorkflowStepDefinition("reserve-inventory", "Reserve Inventory", "inventory.reserve", null, null),
                        new WorkflowStepDefinition("fraud-check", "Fraud Check", "fraud.check", null, null),
                        new WorkflowStepDefinition("arrange-shipment", "Arrange Shipment", "shipping.arrange", null, null),
                        new WorkflowStepDefinition("send-confirmation", "Send Confirmation", "notification.send", null, null)
                ),
                List.of(
                        new WorkflowEdgeDefinition("validate-payment", "reserve-inventory"),
                        new WorkflowEdgeDefinition("validate-payment", "fraud-check"),
                        new WorkflowEdgeDefinition("reserve-inventory", "arrange-shipment"),
                        new WorkflowEdgeDefinition("fraud-check", "arrange-shipment"),
                        new WorkflowEdgeDefinition("arrange-shipment", "send-confirmation")
                )
        ));

        WorkflowRunView started = workflowRunService.startRun(new StartWorkflowRunCommand(
                orderWorkflow.id(),
                "API",
                "order-e2e-500",
                jsonMapper.createObjectNode().put("orderId", "ord-500")
        )).run();

        Awaitility.await()
                .atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(100))
                .untilAsserted(() -> {
                    WorkflowRunView current = workflowRunService.getRun(started.id());
                    assertThat(current.status()).isEqualTo(RunStatus.COMPLETED);
                });

        WorkflowRunView completed = workflowRunService.getRun(started.id());
        assertThat(completed.tasks()).hasSize(5);
        assertThat(completed.tasks()).extracting(TaskView::status).containsOnly(TaskStatus.SUCCEEDED);
        assertThat(completed.tasks()).allSatisfy(t -> assertThat(t.attempts()).hasSize(1));

        TaskView shipment = completed.tasks().stream()
                .filter(t -> "arrange-shipment".equals(t.stepKey()))
                .findFirst()
                .orElseThrow();
        assertThat(shipment.outputPayload().path("shipmentScheduled").asBoolean()).isTrue();
        assertThat(shipment.outputPayload().path("inventoryVerified").asBoolean()).isTrue();
        assertThat(shipment.outputPayload().path("riskDecision").asString()).isEqualTo("APPROVED");

        assertThat(executionAuditQueryService.listEventTypesForRun(completed.id()))
                .contains("RUN_STARTED", "TASK_CLAIMED", "TASK_SUCCEEDED", "RUN_COMPLETED");
    }
}
