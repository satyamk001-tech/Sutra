package com.sutra.core;

import com.sutra.contracts.dto.ClaimedTask;
import com.sutra.contracts.dto.HeartbeatResult;
import com.sutra.contracts.model.BackoffStrategy;
import com.sutra.contracts.model.RetryPolicy;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import com.sutra.contracts.model.WorkerStatus;
import com.sutra.contracts.spi.StaleLeaseException;
import com.sutra.core.taskengine.LeaseRecoveryService;
import com.sutra.core.taskengine.StartWorkflowRunCommand;
import com.sutra.core.taskengine.TaskDispatchService;
import com.sutra.core.taskengine.TaskView;
import com.sutra.core.taskengine.WorkflowRunService;
import com.sutra.core.taskengine.WorkflowRunView;
import com.sutra.core.workermanagement.WorkerRegistryService;
import com.sutra.core.workermanagement.WorkerView;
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

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(classes = SutraCoreTestApplication.class)
@Import(PostgresTestConfig.class)
class LeaseRecoveryAndFailureIT {

    @Autowired
    private WorkflowCatalogService workflowCatalogService;

    @Autowired
    private WorkflowRunService workflowRunService;

    @Autowired
    private WorkerRegistryService workerRegistryService;

    @Autowired
    private TaskDispatchService taskDispatchService;

    @Autowired
    private LeaseRecoveryService leaseRecoveryService;

    @Autowired
    private JdbcClient jdbcClient;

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
    void recoversExpiredLeaseReapsDeadWorkerAndRejectsZombieCompletion() {
        WorkflowDefinitionView workflow = workflowCatalogService.registerWorkflow(new RegisterWorkflowCommand(
                "lease-recovery-it",
                1,
                "Lease expiry recovery verification",
                List.of(new WorkflowStepDefinition(
                        "step-1",
                        "Step 1",
                        "payment.validate",
                        null,
                        new RetryPolicy(3, BackoffStrategy.FIXED, 0, 1.0, 30)
                )),
                List.of()
        ));

        WorkflowRunView run = workflowRunService.startRun(
                new StartWorkflowRunCommand(workflow.id(), "API", "lease-it-1", null)
        ).run();

        UUID crashedWorker = workerRegistryService.registerWorker(
                "crashed-worker", "host-1", List.of("payment.validate"), 2);
        UUID healthyWorker = workerRegistryService.registerWorker(
                "healthy-worker", "host-2", List.of("payment.validate"), 2);

        ClaimedTask claimed = taskDispatchService.claimNextTask(
                crashedWorker, List.of("payment.validate"), Duration.ofSeconds(10)).orElseThrow();
        assertThat(claimed.fencingToken()).isEqualTo(1L);

        // Simulate worker crash & stale lease/heartbeat
        jdbcClient.sql("""
                        UPDATE tasks
                        SET lease_expires_at = clock_timestamp() - INTERVAL '60 seconds'
                        WHERE id = :taskId
                        """)
                .param("taskId", claimed.taskId())
                .update();
        jdbcClient.sql("""
                        UPDATE workers
                        SET last_heartbeat_at = clock_timestamp() - INTERVAL '90 seconds'
                        WHERE id = :workerId
                        """)
                .param("workerId", crashedWorker)
                .update();

        assertThat(leaseRecoveryService.recoverExpiredLeases()).isEqualTo(1);
        assertThat(workerRegistryService.reapDeadWorkers(Duration.ofSeconds(30))).isEqualTo(1);

        List<WorkerView> workers = workerRegistryService.listWorkers(10);
        assertThat(workers)
                .filteredOn(w -> w.id().equals(crashedWorker))
                .singleElement()
                .satisfies(w -> assertThat(w.status()).isEqualTo(WorkerStatus.DEAD));

        String attemptStatus = jdbcClient.sql("""
                        SELECT status
                        FROM task_attempts
                        WHERE task_id = :taskId AND fencing_token = 1
                        """)
                .param("taskId", claimed.taskId())
                .query(String.class)
                .single();
        assertThat(attemptStatus).isEqualTo("TIMED_OUT");

        ClaimedTask reclaimed = taskDispatchService.claimNextTask(
                healthyWorker, List.of("payment.validate"), Duration.ofSeconds(30)).orElseThrow();
        assertThat(reclaimed.attemptNumber()).isEqualTo(2);
        assertThat(reclaimed.fencingToken()).isEqualTo(2L);

        // Zombie crashed worker wakes up late with stale token 1
        assertThatThrownBy(() -> taskDispatchService.completeTask(
                claimed.taskId(), crashedWorker, 1L, "{\"zombie\":true}"))
                .isInstanceOf(StaleLeaseException.class);

        taskDispatchService.completeTask(reclaimed.taskId(), healthyWorker, 2L, "{\"ok\":true}");
        assertThat(workflowRunService.getRun(run.id()).status()).isEqualTo(RunStatus.COMPLETED);
    }

    @Test
    void propagatesUpstreamFailureRevertsOnManualRetryAndSupportsCooperativeCancel() {
        WorkflowDefinitionView workflow = workflowCatalogService.registerWorkflow(new RegisterWorkflowCommand(
                "cascade-and-cancel-it",
                1,
                null,
                List.of(
                        new WorkflowStepDefinition("step-1", "S1", "payment.validate", null,
                                new RetryPolicy(1, BackoffStrategy.FIXED, 0, 1.0, 60)),
                        new WorkflowStepDefinition("step-2", "S2", "inventory.reserve", null, null)
                ),
                List.of(new WorkflowEdgeDefinition("step-1", "step-2"))
        ));

        WorkflowRunView failedRun = workflowRunService.startRun(
                new StartWorkflowRunCommand(workflow.id(), "API", "cascade-it", null)).run();
        UUID worker = workerRegistryService.registerWorker(
                "worker-retry", "host-1", List.of("payment.validate", "inventory.reserve"), 2);

        ClaimedTask firstClaim = taskDispatchService.claimNextTask(
                worker, List.of("payment.validate"), Duration.ofSeconds(30)).orElseThrow();
        taskDispatchService.failTask(firstClaim.taskId(), worker, 1L, "hard error", null, false);

        WorkflowRunView afterFail = workflowRunService.getRun(failedRun.id());
        assertThat(afterFail.status()).isEqualTo(RunStatus.FAILED);
        assertThat(afterFail.tasks())
                .filteredOn(t -> "step-2".equals(t.stepKey()))
                .singleElement()
                .satisfies(t -> assertThat(t.status()).isEqualTo(TaskStatus.UPSTREAM_FAILED));

        TaskView retried = workflowRunService.manualRetryTask(firstClaim.taskId());
        assertThat(retried.status()).isEqualTo(TaskStatus.READY);

        WorkflowRunView reopened = workflowRunService.getRun(failedRun.id());
        assertThat(reopened.status()).isEqualTo(RunStatus.RUNNING);
        assertThat(reopened.tasks())
                .filteredOn(t -> "step-2".equals(t.stepKey()))
                .singleElement()
                .satisfies(t -> assertThat(t.status()).isEqualTo(TaskStatus.PENDING));

        ClaimedTask activeClaim = taskDispatchService.claimNextTask(
                worker, List.of("payment.validate"), Duration.ofSeconds(30)).orElseThrow();
        WorkflowRunView cancelling = workflowRunService.cancelRun(failedRun.id());
        assertThat(cancelling.status()).isEqualTo(RunStatus.CANCELLING);

        HeartbeatResult hb = taskDispatchService.renewLease(
                activeClaim.taskId(), worker, activeClaim.fencingToken(), Duration.ofSeconds(30));
        assertThat(hb.cancelRequested()).isTrue();
    }

    @Test
    void verifiesPartialQueueIndexPlanIsExecutable() {
        List<String> planLines = jdbcClient.sql("""
                        EXPLAIN (ANALYZE, FORMAT TEXT)
                        SELECT t.id
                        FROM tasks t
                        JOIN workflow_runs r ON r.id = t.run_id
                        WHERE t.status IN ('READY', 'RETRY_SCHEDULED')
                          AND (t.next_attempt_at IS NULL OR t.next_attempt_at <= clock_timestamp())
                          AND r.status = 'RUNNING'
                          AND t.task_type = ANY(ARRAY['payment.validate'])
                        ORDER BY t.next_attempt_at ASC NULLS FIRST, t.created_at ASC, t.id ASC
                        LIMIT 1
                        """)
                .query(String.class)
                .list();

        assertThat(planLines).isNotEmpty();
    }
}
