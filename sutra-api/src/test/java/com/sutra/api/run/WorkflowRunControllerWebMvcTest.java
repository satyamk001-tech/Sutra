package com.sutra.api.run;

import com.sutra.api.web.SutraApiExceptionHandler;
import com.sutra.api.web.SutraSecurityConfig;
import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.AttemptStatus;
import com.sutra.contracts.model.OutboxStatus;
import com.sutra.contracts.model.RetryPolicy;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import com.sutra.contracts.model.WorkflowStatus;
import com.sutra.core.eventsaudit.ExecutionAuditQueryService;
import com.sutra.core.eventsaudit.ExecutionEventView;
import com.sutra.core.taskengine.InvalidRunStateException;
import com.sutra.core.taskengine.InvalidTaskStateException;
import com.sutra.core.taskengine.StartWorkflowRunResult;
import com.sutra.core.taskengine.TaskAttemptView;
import com.sutra.core.taskengine.TaskView;
import com.sutra.core.taskengine.WorkflowNotActiveException;
import com.sutra.core.taskengine.WorkflowRunNotFoundException;
import com.sutra.core.taskengine.WorkflowRunService;
import com.sutra.core.taskengine.WorkflowRunView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = WorkflowRunController.class)
@Import({SutraApiExceptionHandler.class, SutraSecurityConfig.class})
class WorkflowRunControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @MockitoBean
    private WorkflowRunService workflowRunService;

    @MockitoBean
    private ExecutionAuditQueryService executionAuditQueryService;

    @Test
    void startsRunWithCreatedStatusAndReplaysWithOkStatus() throws Exception {
        UUID workflowId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T07:00:00Z");

        WorkflowRunView runView = new WorkflowRunView(
                runId,
                workflowId,
                RunStatus.RUNNING,
                "API",
                "idem-1",
                jsonMapper.createObjectNode().put("orderId", "ord-1"),
                null,
                null,
                0L,
                now,
                now,
                null,
                null,
                List.of(new TaskView(
                        taskId,
                        runId,
                        UUID.randomUUID(),
                        "validate-payment",
                        "payment.validate",
                        TaskStatus.READY,
                        jsonMapper.createObjectNode().put("orderId", "ord-1"),
                        null,
                        0,
                        RetryPolicy.defaults(),
                        0,
                        0L,
                        null,
                        null,
                        null,
                        now,
                        null,
                        now,
                        null,
                        null,
                        now
                ))
        );

        when(workflowRunService.startRun(any()))
                .thenReturn(new StartWorkflowRunResult(runView, true))
                .thenReturn(new StartWorkflowRunResult(runView, false));

        String requestBody = """
                {
                  "inputPayload": { "orderId": "ord-1" }
                }
                """;

        mockMvc.perform(post("/api/workflows/{workflowId}/runs", workflowId)
                        .header("Idempotency-Key", "idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/runs/" + runId))
                .andExpect(jsonPath("$.id").value(runId.toString()))
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.idempotencyKey").value("idem-1"))
                .andExpect(jsonPath("$.tasks[0].status").value("READY"));

        mockMvc.perform(post("/api/workflows/{workflowId}/runs", workflowId)
                        .header("Idempotency-Key", "idem-1"))
                .andExpect(status().isOk())
                .andExpect(header().string("Location", "/api/runs/" + runId))
                .andExpect(jsonPath("$.id").value(runId.toString()));
    }

    @Test
    void returnsConflictProblemDetailForNonActiveWorkflow() throws Exception {
        UUID workflowId = UUID.randomUUID();
        when(workflowRunService.startRun(any()))
                .thenThrow(new WorkflowNotActiveException(workflowId, WorkflowStatus.ARCHIVED));

        mockMvc.perform(post("/api/workflows/{workflowId}/runs", workflowId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:workflow-not-active"))
                .andExpect(jsonPath("$.workflowStatus").value("ARCHIVED"));
    }

    @Test
    void listsRunEventsAndReturnsNotFoundForMissingRun() throws Exception {
        UUID runId = UUID.randomUUID();
        UUID missingRunId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T07:00:00Z");

        when(workflowRunService.getRunForTenant(runId, "default")).thenReturn(new WorkflowRunView(
                runId,
                UUID.randomUUID(),
                RunStatus.RUNNING,
                "API",
                null,
                jsonMapper.createObjectNode(),
                null,
                null,
                0L,
                now,
                now,
                null,
                null,
                List.of()
        ));
        when(executionAuditQueryService.listEventsForRun(runId)).thenReturn(List.of(
                new ExecutionEventView(
                        1L,
                        UUID.randomUUID(),
                        AggregateType.RUN,
                        runId,
                        runId,
                        null,
                        "RUN_STARTED",
                        jsonMapper.createObjectNode().put("taskCount", 1),
                        now,
                        OutboxStatus.RECORDED,
                        null
                )
        ));
        when(workflowRunService.getRunForTenant(missingRunId, "default"))
                .thenThrow(new WorkflowRunNotFoundException(missingRunId));

        mockMvc.perform(get("/api/runs/{runId}/events", runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].eventType").value("RUN_STARTED"))
                .andExpect(jsonPath("$[0].payload.taskCount").value(1));

        mockMvc.perform(get("/api/runs/{runId}", missingRunId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:run-not-found"));
    }

    @Test
    void retriesFailedTaskOrReturnsConflictProblemDetail() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID busyTaskId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T09:00:00Z");

        when(workflowRunService.manualRetryTaskForTenant(taskId, "default")).thenReturn(new TaskView(
                taskId,
                runId,
                UUID.randomUUID(),
                "reserve-inventory",
                "inventory.reserve",
                TaskStatus.READY,
                jsonMapper.createObjectNode(),
                null,
                3,
                RetryPolicy.defaults(),
                0,
                3L,
                null,
                null,
                null,
                now,
                null,
                now,
                null,
                null,
                now
        ));
        when(workflowRunService.manualRetryTaskForTenant(busyTaskId, "default")).thenThrow(
                new InvalidTaskStateException(busyTaskId, TaskStatus.RUNNING, "Cannot retry RUNNING task"));

        mockMvc.perform(post("/api/tasks/{taskId}/retry", taskId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(taskId.toString()))
                .andExpect(jsonPath("$.status").value("READY"));

        mockMvc.perform(post("/api/tasks/{taskId}/retry", busyTaskId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:invalid-task-state"))
                .andExpect(jsonPath("$.currentStatus").value("RUNNING"));
    }

    @Test
    void cancelsActiveRunOrReturnsConflictWhenTerminal() throws Exception {
        UUID runId = UUID.randomUUID();
        UUID completedRunId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T09:00:00Z");

        when(workflowRunService.cancelRunForTenant(runId, "default")).thenReturn(new WorkflowRunView(
                runId,
                UUID.randomUUID(),
                RunStatus.CANCELLING,
                "API",
                null,
                jsonMapper.createObjectNode(),
                null,
                null,
                1L,
                now,
                now,
                null,
                null,
                List.of()
        ));
        when(workflowRunService.cancelRunForTenant(completedRunId, "default")).thenThrow(
                new InvalidRunStateException(completedRunId, RunStatus.COMPLETED, "Already completed"));

        mockMvc.perform(post("/api/runs/{runId}/cancel", runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLING"));

        mockMvc.perform(post("/api/runs/{runId}/cancel", completedRunId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:invalid-run-state"))
                .andExpect(jsonPath("$.currentStatus").value("COMPLETED"));
    }

    @Test
    void listsRunTasksIncludingAttemptHistory() throws Exception {
        UUID runId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T10:00:00Z");

        when(workflowRunService.listTasksForRunForTenant(runId, "default")).thenReturn(List.of(
                new TaskView(
                        taskId,
                        runId,
                        UUID.randomUUID(),
                        "validate-payment",
                        "payment.validate",
                        TaskStatus.SUCCEEDED,
                        jsonMapper.createObjectNode().put("orderId", "ord-9"),
                        jsonMapper.createObjectNode().put("paymentAuthorized", true),
                        1,
                        RetryPolicy.defaults(),
                        0,
                        1L,
                        null,
                        null,
                        null,
                        now,
                        null,
                        now,
                        now,
                        now,
                        now,
                        List.of(new TaskAttemptView(
                                attemptId,
                                taskId,
                                runId,
                                1,
                                1L,
                                workerId,
                                AttemptStatus.SUCCEEDED,
                                now.minusSeconds(2),
                                now,
                                2000L,
                                null
                        ))
                )
        ));

        mockMvc.perform(get("/api/runs/{runId}/tasks", runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].stepKey").value("validate-payment"))
                .andExpect(jsonPath("$[0].attempts[0].attemptNumber").value(1))
                .andExpect(jsonPath("$[0].attempts[0].fencingToken").value(1))
                .andExpect(jsonPath("$[0].attempts[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$[0].attempts[0].durationMs").value(2000));
    }

    @Test
    void opensTextEventStreamForTerminalRun() throws Exception {
        UUID runId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T10:00:00Z");

        when(workflowRunService.getRunForTenant(runId, "default")).thenReturn(new WorkflowRunView(
                runId,
                UUID.randomUUID(),
                RunStatus.COMPLETED,
                "API",
                null,
                jsonMapper.createObjectNode(),
                jsonMapper.createObjectNode(),
                null,
                2L,
                now,
                now,
                now,
                null,
                List.of()
        ));
        when(executionAuditQueryService.listEventsForRun(runId)).thenReturn(List.of());

        mockMvc.perform(get("/api/runs/{runId}/stream", runId))
                .andExpect(status().isOk());
    }

    @Test
    void listsFilteredRunsByStatusAndWorkflowId() throws Exception {
        UUID runId = UUID.randomUUID();
        UUID workflowId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T10:30:00Z");

        when(workflowRunService.listRecentRuns(10, RunStatus.FAILED, workflowId)).thenReturn(List.of(
                new WorkflowRunView(
                        runId,
                        workflowId,
                        RunStatus.FAILED,
                        "API",
                        null,
                        jsonMapper.createObjectNode(),
                        null,
                        "Step fraud-check failed",
                        1L,
                        now,
                        now,
                        now,
                        null,
                        List.of()
                )
        ));

        mockMvc.perform(get("/api/runs")
                        .param("limit", "10")
                        .param("status", "FAILED")
                        .param("workflowId", workflowId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(runId.toString()))
                .andExpect(jsonPath("$[0].status").value("FAILED"))
                .andExpect(jsonPath("$[0].failureReason").value("Step fraud-check failed"));
    }

    @Test
    void launchesIdempotentSagaCompensationRunForFailedRun() throws Exception {
        UUID origRunId = UUID.randomUUID();
        UUID compRunId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T11:15:00Z");

        when(workflowRunService.compensateRunForTenant(origRunId, "default")).thenReturn(new StartWorkflowRunResult(
                new WorkflowRunView(
                        compRunId,
                        UUID.randomUUID(),
                        RunStatus.RUNNING,
                        "COMPENSATION",
                        "compensate:" + origRunId,
                        jsonMapper.createObjectNode(),
                        null,
                        null,
                        0L,
                        now,
                        now,
                        null,
                        null,
                        List.of()
                ),
                true
        ));

        mockMvc.perform(post("/api/runs/{runId}/compensate", origRunId))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/runs/" + compRunId))
                .andExpect(jsonPath("$.triggerType").value("COMPENSATION"))
                .andExpect(jsonPath("$.idempotencyKey").value("compensate:" + origRunId));
    }

    @Test
    void blocksCrossTenantIdorReadAndCancelWithNotFound() throws Exception {
        UUID runId = UUID.randomUUID();
        when(workflowRunService.getRunForTenant(runId, "tenant-b"))
                .thenThrow(new WorkflowRunNotFoundException(runId));
        when(workflowRunService.cancelRunForTenant(runId, "tenant-b"))
                .thenThrow(new WorkflowRunNotFoundException(runId));

        mockMvc.perform(get("/api/runs/{runId}", runId)
                        .header("X-Sutra-Tenant-Id", "tenant-b"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:run-not-found"));

        mockMvc.perform(post("/api/runs/{runId}/cancel", runId)
                        .header("X-Sutra-Tenant-Id", "tenant-b"))
                .andExpect(status().isNotFound());
    }

    @Test
    void listsPagedRunsAndDeadLetterTasksViaV1Routes() throws Exception {
        UUID workflowId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-10T01:00:00Z");

        when(workflowRunService.listRunsPage(1, 5, RunStatus.FAILED, workflowId, "tenant-a"))
                .thenReturn(List.of(new WorkflowRunView(
                        runId, workflowId, RunStatus.FAILED, "API", "k1",
                        jsonMapper.createObjectNode(), null, "boom", 2L,
                        now, now, now, null, List.of(), "tenant-a", null
                )));
        when(workflowRunService.countRuns(RunStatus.FAILED, workflowId, "tenant-a")).thenReturn(11L);

        mockMvc.perform(get("/api/v1/runs/paged")
                        .header("X-Sutra-Tenant-Id", "tenant-a")
                        .param("page", "1")
                        .param("size", "5")
                        .param("status", "FAILED")
                        .param("workflowId", workflowId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(runId.toString()))
                .andExpect(jsonPath("$.totalElements").value(11))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.hasNext").value(true));

        when(workflowRunService.listDeadLetterTasks(0, 10, "tenant-a"))
                .thenReturn(List.of(new TaskView(
                        taskId, runId, UUID.randomUUID(), "charge-card", "payment.charge",
                        TaskStatus.FAILED, jsonMapper.createObjectNode(), null, 3,
                        RetryPolicy.defaults(), 0, 2L, null, null, null, null, "gateway timeout",
                        now, now, now, now, List.of()
                )));
        when(workflowRunService.countDeadLetterTasks("tenant-a")).thenReturn(1L);

        mockMvc.perform(get("/api/v1/tasks/dead-letter")
                        .header("X-Sutra-Tenant-Id", "tenant-a")
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(taskId.toString()))
                .andExpect(jsonPath("$.items[0].status").value("FAILED"))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.hasNext").value(false));
    }
}
