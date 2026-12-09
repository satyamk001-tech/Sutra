package com.sutra.core;

import com.sutra.contracts.dto.ClaimedTask;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import com.sutra.contracts.spi.StaleLeaseException;
import com.sutra.core.taskengine.StartWorkflowRunCommand;
import com.sutra.core.taskengine.TaskDispatchService;
import com.sutra.core.taskengine.TaskView;
import com.sutra.core.taskengine.WorkflowRunService;
import com.sutra.core.taskengine.WorkflowRunView;
import com.sutra.core.workermanagement.WorkerRegistryService;
import com.sutra.core.workflow.RegisterWorkflowCommand;
import com.sutra.core.workflow.WorkflowCatalogService;
import com.sutra.core.workflow.WorkflowDefinitionView;
import com.sutra.core.workflow.WorkflowEdgeDefinition;
import com.sutra.core.workflow.WorkflowStepDefinition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(classes = SutraCoreTestApplication.class)
@Import(PostgresTestConfig.class)
class DiamondExecutionIT {

    @Autowired
    private WorkflowCatalogService workflowCatalogService;

    @Autowired
    private WorkflowRunService workflowRunService;

    @Autowired
    private WorkerRegistryService workerRegistryService;

    @Autowired
    private TaskDispatchService taskDispatchService;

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
    void enforcesSkipLockedZeroDoubleClaimParallelDiamondFanInAndFencing() throws Exception {
        WorkflowDefinitionView workflow = workflowCatalogService.registerWorkflow(new RegisterWorkflowCommand(
                "diamond-it",
                1,
                "Parallel diamond IT",
                List.of(
                        new WorkflowStepDefinition("validate-payment", "Validate", "payment.validate", null, null),
                        new WorkflowStepDefinition("reserve-inventory", "Reserve", "inventory.reserve", null, null),
                        new WorkflowStepDefinition("fraud-check", "Fraud", "fraud.check", null, null),
                        new WorkflowStepDefinition("arrange-shipment", "Ship", "shipping.arrange", null, null)
                ),
                List.of(
                        new WorkflowEdgeDefinition("validate-payment", "reserve-inventory"),
                        new WorkflowEdgeDefinition("validate-payment", "fraud-check"),
                        new WorkflowEdgeDefinition("reserve-inventory", "arrange-shipment"),
                        new WorkflowEdgeDefinition("fraud-check", "arrange-shipment")
                )
        ));

        WorkflowRunView run = workflowRunService.startRun(
                new StartWorkflowRunCommand(workflow.id(), "API", "diamond-run-1",
                        jsonMapper.createObjectNode().put("orderId", "ord-77"))
        ).run();

        UUID worker1 = workerRegistryService.registerWorker(
                "worker-1", "host-1", List.of("payment.validate", "inventory.reserve", "fraud.check", "shipping.arrange"), 4);
        UUID worker2 = workerRegistryService.registerWorker(
                "worker-2", "host-2", List.of("payment.validate", "inventory.reserve", "fraud.check", "shipping.arrange"), 4);

        ClaimedTask root = taskDispatchService.claimNextTask(
                worker1, List.of("payment.validate"), Duration.ofSeconds(30)).orElseThrow();
        assertThat(taskDispatchService.claimNextTask(
                worker2, List.of("payment.validate"), Duration.ofSeconds(30))).isEmpty();

        assertThatThrownBy(() -> taskDispatchService.completeTask(root.taskId(), worker2, 1L, "{}"))
                .isInstanceOf(StaleLeaseException.class);
        assertThatThrownBy(() -> taskDispatchService.completeTask(root.taskId(), worker1, 999L, "{}"))
                .isInstanceOf(StaleLeaseException.class);

        taskDispatchService.completeTask(root.taskId(), worker1, root.fencingToken(), "{\"paymentId\":\"pay-1\"}");

        ClaimedTask branchA = taskDispatchService.claimNextTask(
                worker1, List.of("inventory.reserve", "fraud.check"), Duration.ofSeconds(30)).orElseThrow();
        ClaimedTask branchB = taskDispatchService.claimNextTask(
                worker2, List.of("inventory.reserve", "fraud.check"), Duration.ofSeconds(30)).orElseThrow();
        assertThat(branchA.taskId()).isNotEqualTo(branchB.taskId());

        CyclicBarrier barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Void> completeA = () -> {
                barrier.await();
                taskDispatchService.completeTask(branchA.taskId(), worker1, branchA.fencingToken(), "{\"okA\":true}");
                return null;
            };
            Callable<Void> completeB = () -> {
                barrier.await();
                taskDispatchService.completeTask(branchB.taskId(), worker2, branchB.fencingToken(), "{\"okB\":true}");
                return null;
            };
            Future<Void> f1 = pool.submit(completeA);
            Future<Void> f2 = pool.submit(completeB);
            f1.get();
            f2.get();
        }

        ClaimedTask joinTask = taskDispatchService.claimNextTask(
                worker1, List.of("shipping.arrange"), Duration.ofSeconds(30)).orElseThrow();
        taskDispatchService.completeTask(joinTask.taskId(), worker1, joinTask.fencingToken(), "{\"shipped\":true}");

        WorkflowRunView finished = workflowRunService.getRun(run.id());
        assertThat(finished.status()).isEqualTo(RunStatus.COMPLETED);
        assertThat(finished.tasks())
                .extracting(TaskView::status)
                .containsOnly(TaskStatus.SUCCEEDED);
    }
}
