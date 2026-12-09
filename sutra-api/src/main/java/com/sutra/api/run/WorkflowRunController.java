package com.sutra.api.run;

import com.sutra.core.eventsaudit.ExecutionAuditQueryService;
import com.sutra.core.taskengine.StartWorkflowRunCommand;
import com.sutra.core.taskengine.StartWorkflowRunResult;
import com.sutra.core.taskengine.TaskView;
import com.sutra.core.taskengine.WorkflowRunService;
import com.sutra.core.taskengine.WorkflowRunView;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * REST endpoints for instantiating workflow runs and inspecting run, task, and audit state.
 */
@RestController
public class WorkflowRunController {

    private final WorkflowRunService workflowRunService;
    private final ExecutionAuditQueryService executionAuditQueryService;

    public WorkflowRunController(
            WorkflowRunService workflowRunService,
            ExecutionAuditQueryService executionAuditQueryService
    ) {
        this.workflowRunService = Objects.requireNonNull(
                workflowRunService, "workflowRunService must not be null");
        this.executionAuditQueryService = Objects.requireNonNull(
                executionAuditQueryService, "executionAuditQueryService must not be null");
    }

    @GetMapping("/api/runs")
    public ResponseEntity<List<WorkflowRunResponse>> listRuns(
            @RequestParam(name = "limit", defaultValue = "25") int limit
    ) {
        List<WorkflowRunResponse> runs = workflowRunService.listRecentRuns(limit).stream()
                .map(WorkflowRunResponse::from)
                .toList();
        return ResponseEntity.ok(runs);
    }

    @PostMapping("/api/workflows/{workflowId}/runs")
    public ResponseEntity<WorkflowRunResponse> startRun(
            @PathVariable UUID workflowId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody(required = false) StartRunRequest request
    ) {
        StartWorkflowRunCommand command = new StartWorkflowRunCommand(
                workflowId,
                request != null ? request.triggerType() : null,
                idempotencyKey,
                request != null ? request.inputPayload() : null
        );
        StartWorkflowRunResult result = workflowRunService.startRun(command);
        WorkflowRunResponse body = WorkflowRunResponse.from(result.run());
        URI location = URI.create("/api/runs/" + body.id());
        if (result.created()) {
            return ResponseEntity.created(location).body(body);
        }
        return ResponseEntity.ok().location(location).body(body);
    }

    @GetMapping("/api/runs/{runId}")
    public ResponseEntity<WorkflowRunResponse> getRun(@PathVariable UUID runId) {
        WorkflowRunView run = workflowRunService.getRun(runId);
        return ResponseEntity.ok(WorkflowRunResponse.from(run));
    }

    @GetMapping("/api/runs/{runId}/tasks")
    public ResponseEntity<List<WorkflowRunResponse.TaskSummaryResponse>> listRunTasks(@PathVariable UUID runId) {
        List<WorkflowRunResponse.TaskSummaryResponse> tasks = workflowRunService.listTasksForRun(runId).stream()
                .map(WorkflowRunResponse.TaskSummaryResponse::from)
                .toList();
        return ResponseEntity.ok(tasks);
    }

    @GetMapping("/api/runs/{runId}/events")
    public ResponseEntity<List<ExecutionEventResponse>> listRunEvents(@PathVariable UUID runId) {
        workflowRunService.getRun(runId);
        List<ExecutionEventResponse> events = executionAuditQueryService.listEventsForRun(runId).stream()
                .map(ExecutionEventResponse::from)
                .toList();
        return ResponseEntity.ok(events);
    }

    @PostMapping("/api/tasks/{taskId}/retry")
    public ResponseEntity<WorkflowRunResponse.TaskSummaryResponse> retryTask(@PathVariable UUID taskId) {
        TaskView retried = workflowRunService.manualRetryTask(taskId);
        return ResponseEntity.ok(WorkflowRunResponse.TaskSummaryResponse.from(retried));
    }

    @PostMapping("/api/runs/{runId}/cancel")
    public ResponseEntity<WorkflowRunResponse> cancelRun(@PathVariable UUID runId) {
        WorkflowRunView cancelled = workflowRunService.cancelRun(runId);
        return ResponseEntity.ok(WorkflowRunResponse.from(cancelled));
    }
}
