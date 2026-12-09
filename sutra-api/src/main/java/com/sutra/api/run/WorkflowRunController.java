package com.sutra.api.run;

import com.sutra.api.web.TenantAndTraceContext;
import com.sutra.contracts.model.RunStatus;
import com.sutra.core.eventsaudit.ExecutionAuditQueryService;
import com.sutra.core.taskengine.StartWorkflowRunCommand;
import com.sutra.core.taskengine.StartWorkflowRunResult;
import com.sutra.core.taskengine.TaskView;
import com.sutra.core.taskengine.WorkflowRunService;
import com.sutra.core.taskengine.WorkflowRunView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * REST endpoints for instantiating workflow runs and inspecting run, task, and audit state.
 */
@RestController
@ConditionalOnProperty(prefix = "sutra.api.modules.runs", name = "enabled", havingValue = "true", matchIfMissing = true)
@Tag(name = "Workflow Runs", description = "Start, stream, inspect, retry, and cancel workflow runs")
public class WorkflowRunController implements DisposableBean {

    private final WorkflowRunService workflowRunService;
    private final ExecutionAuditQueryService executionAuditQueryService;
    private final ScheduledExecutorService streamScheduler = Executors.newScheduledThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "sutra-run-sse");
        thread.setDaemon(true);
        return thread;
    });

    public WorkflowRunController(
            WorkflowRunService workflowRunService,
            ExecutionAuditQueryService executionAuditQueryService
    ) {
        this.workflowRunService = Objects.requireNonNull(
                workflowRunService, "workflowRunService must not be null");
        this.executionAuditQueryService = Objects.requireNonNull(
                executionAuditQueryService, "executionAuditQueryService must not be null");
    }

    @GetMapping({"/api/runs", "/api/v1/runs"})
    @Operation(summary = "List recent workflow runs with optional status, workflowId, and tenantId filters")
    public ResponseEntity<List<WorkflowRunResponse>> listRuns(
            @RequestParam(name = "limit", defaultValue = "25") int limit,
            @RequestParam(name = "status", required = false) RunStatus status,
            @RequestParam(name = "workflowId", required = false) UUID workflowId,
            @RequestParam(name = "tenantId", required = false) String tenantId
    ) {
        String callerTenant = TenantAndTraceContext.currentTenantId();
        String effectiveTenantId;
        if (TenantAndTraceContext.isTenantLocked() || !"ADMIN".equals(TenantAndTraceContext.currentRole())) {
            effectiveTenantId = callerTenant;
        } else if (tenantId != null && !tenantId.isBlank()) {
            effectiveTenantId = tenantId.trim();
        } else if (!TenantAndTraceContext.DEFAULT_TENANT.equals(callerTenant)) {
            effectiveTenantId = callerTenant;
        } else {
            effectiveTenantId = null;
        }
        List<WorkflowRunView> matched = effectiveTenantId != null
                ? workflowRunService.listRecentRuns(limit, status, workflowId, effectiveTenantId)
                : workflowRunService.listRecentRuns(limit, status, workflowId);
        List<WorkflowRunResponse> runs = matched.stream()
                .map(WorkflowRunResponse::from)
                .toList();
        return ResponseEntity.ok(runs);
    }

    @PostMapping({"/api/workflows/{workflowId}/runs", "/api/v1/workflows/{workflowId}/runs"})
    @Operation(summary = "Start a workflow run from an ACTIVE definition (supports Idempotency-Key)")
    public ResponseEntity<WorkflowRunResponse> startRun(
            @PathVariable UUID workflowId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody(required = false) StartRunRequest request
    ) {
        StartWorkflowRunCommand command = new StartWorkflowRunCommand(
                workflowId,
                request != null ? request.triggerType() : null,
                idempotencyKey,
                request != null ? request.inputPayload() : null,
                TenantAndTraceContext.currentTenantId(),
                TenantAndTraceContext.currentTraceparent()
        );
        StartWorkflowRunResult result = workflowRunService.startRun(command);
        WorkflowRunResponse body = WorkflowRunResponse.from(result.run());
        URI location = URI.create("/api/runs/" + body.id());
        if (result.created()) {
            return ResponseEntity.created(location).body(body);
        }
        return ResponseEntity.ok().location(location).body(body);
    }

    @GetMapping({"/api/runs/{runId}", "/api/v1/runs/{runId}"})
    public ResponseEntity<WorkflowRunResponse> getRun(@PathVariable UUID runId) {
        WorkflowRunView run = workflowRunService.getRunForTenant(runId, TenantAndTraceContext.currentTenantId());
        return ResponseEntity.ok(WorkflowRunResponse.from(run));
    }

    @GetMapping({"/api/runs/{runId}/tasks", "/api/v1/runs/{runId}/tasks"})
    public ResponseEntity<List<WorkflowRunResponse.TaskSummaryResponse>> listRunTasks(@PathVariable UUID runId) {
        List<WorkflowRunResponse.TaskSummaryResponse> tasks = workflowRunService
                .listTasksForRunForTenant(runId, TenantAndTraceContext.currentTenantId()).stream()
                .map(WorkflowRunResponse.TaskSummaryResponse::from)
                .toList();
        return ResponseEntity.ok(tasks);
    }

    @GetMapping({"/api/runs/{runId}/events", "/api/v1/runs/{runId}/events"})
    public ResponseEntity<List<ExecutionEventResponse>> listRunEvents(@PathVariable UUID runId) {
        workflowRunService.getRunForTenant(runId, TenantAndTraceContext.currentTenantId());
        List<ExecutionEventResponse> events = executionAuditQueryService.listEventsForRun(runId).stream()
                .map(ExecutionEventResponse::from)
                .toList();
        return ResponseEntity.ok(events);
    }

    @PostMapping({"/api/tasks/{taskId}/retry", "/api/v1/tasks/{taskId}/retry"})
    public ResponseEntity<WorkflowRunResponse.TaskSummaryResponse> retryTask(@PathVariable UUID taskId) {
        TaskView retried = workflowRunService.manualRetryTaskForTenant(taskId, TenantAndTraceContext.currentTenantId());
        return ResponseEntity.ok(WorkflowRunResponse.TaskSummaryResponse.from(retried));
    }

    @PostMapping({"/api/runs/{runId}/cancel", "/api/v1/runs/{runId}/cancel"})
    @Operation(summary = "Cooperatively cancel an active workflow run")
    public ResponseEntity<WorkflowRunResponse> cancelRun(@PathVariable UUID runId) {
        WorkflowRunView cancelled = workflowRunService.cancelRunForTenant(runId, TenantAndTraceContext.currentTenantId());
        return ResponseEntity.ok(WorkflowRunResponse.from(cancelled));
    }

    @PostMapping({"/api/runs/{runId}/compensate", "/api/v1/runs/{runId}/compensate"})
    @Operation(summary = "Launch an idempotent reverse-order Saga compensation run for a failed or cancelled run")
    public ResponseEntity<WorkflowRunResponse> compensateRun(@PathVariable UUID runId) {
        StartWorkflowRunResult result = workflowRunService
                .compensateRunForTenant(runId, TenantAndTraceContext.currentTenantId());
        WorkflowRunResponse body = WorkflowRunResponse.from(result.run());
        URI location = URI.create("/api/runs/" + body.id());
        if (result.created()) {
            return ResponseEntity.created(location).body(body);
        }
        return ResponseEntity.ok().location(location).body(body);
    }

    @GetMapping({"/api/runs/paged", "/api/v1/runs/paged"})
    @Operation(summary = "List workflow runs with bounded pagination and optional filters")
    public ResponseEntity<com.sutra.api.web.PagedResponse<WorkflowRunResponse>> listRunsPaged(
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") int page,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "20") int size,
            @org.springframework.web.bind.annotation.RequestParam(required = false) RunStatus status,
            @org.springframework.web.bind.annotation.RequestParam(required = false) UUID workflowId) {
        String tenantId = TenantAndTraceContext.currentTenantId();
        List<WorkflowRunResponse> items = workflowRunService.listRunsPage(page, size, status, workflowId, tenantId)
                .stream()
                .map(WorkflowRunResponse::from)
                .toList();
        long total = workflowRunService.countRuns(status, workflowId, tenantId);
        return ResponseEntity.ok(com.sutra.api.web.PagedResponse.of(items, page, size, total));
    }

    @GetMapping({"/api/tasks/dead-letter", "/api/v1/tasks/dead-letter"})
    @Operation(summary = "List terminal FAILED tasks whose retry budget is exhausted (dead-letter view)")
    public ResponseEntity<com.sutra.api.web.PagedResponse<WorkflowRunResponse.TaskSummaryResponse>> listDeadLetterTasks(
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") int page,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "20") int size) {
        String tenantId = TenantAndTraceContext.currentTenantId();
        List<WorkflowRunResponse.TaskSummaryResponse> items = workflowRunService
                .listDeadLetterTasks(page, size, tenantId)
                .stream()
                .map(WorkflowRunResponse.TaskSummaryResponse::from)
                .toList();
        long total = workflowRunService.countDeadLetterTasks(tenantId);
        return ResponseEntity.ok(com.sutra.api.web.PagedResponse.of(items, page, size, total));
    }

    @GetMapping(path = {"/api/runs/{runId}/stream", "/api/v1/runs/{runId}/stream"}, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamRun(@PathVariable UUID runId) {
        WorkflowRunView initialRun = workflowRunService.getRunForTenant(runId, TenantAndTraceContext.currentTenantId());
        List<ExecutionEventResponse> initialEvents = executionAuditQueryService.listEventsForRun(runId).stream()
                .map(ExecutionEventResponse::from)
                .toList();

        SseEmitter emitter = new SseEmitter(TimeUnit.MINUTES.toMillis(5));
        try {
            emitter.send(SseEmitter.event()
                    .name("run-snapshot")
                    .data(new RunStreamSnapshot(WorkflowRunResponse.from(initialRun), initialEvents)));
        } catch (IOException ex) {
            emitter.completeWithError(ex);
            return emitter;
        }

        if (isTerminalRun(initialRun.status())) {
            emitter.complete();
            return emitter;
        }

        AtomicLong lastVersion = new AtomicLong(initialRun.version());
        AtomicLong lastEventCount = new AtomicLong(initialEvents.size());
        AtomicReference<ScheduledFuture<?>> futureRef = new AtomicReference<>();

        Runnable cleanup = () -> {
            ScheduledFuture<?> scheduled = futureRef.getAndSet(null);
            if (scheduled != null) {
                scheduled.cancel(false);
            }
        };
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            cleanup.run();
            emitter.complete();
        });
        emitter.onError(ignored -> cleanup.run());

        ScheduledFuture<?> future = streamScheduler.scheduleAtFixedRate(() -> {
            try {
                WorkflowRunView run = workflowRunService.getRun(runId);
                List<ExecutionEventResponse> events = executionAuditQueryService.listEventsForRun(runId).stream()
                        .map(ExecutionEventResponse::from)
                        .toList();

                boolean changed = run.version() != lastVersion.get()
                        || events.size() != lastEventCount.get()
                        || isTerminalRun(run.status());

                if (changed) {
                    lastVersion.set(run.version());
                    lastEventCount.set(events.size());
                    emitter.send(SseEmitter.event()
                            .name("run-snapshot")
                            .data(new RunStreamSnapshot(WorkflowRunResponse.from(run), events)));
                }
                if (isTerminalRun(run.status())) {
                    cleanup.run();
                    emitter.complete();
                }
            } catch (Exception ex) {
                cleanup.run();
                emitter.completeWithError(ex);
            }
        }, 500, 500, TimeUnit.MILLISECONDS);
        futureRef.set(future);

        return emitter;
    }

    private static boolean isTerminalRun(RunStatus status) {
        return status == RunStatus.COMPLETED || status == RunStatus.FAILED || status == RunStatus.CANCELLED;
    }

    @Override
    public void destroy() {
        streamScheduler.shutdownNow();
    }

    public record RunStreamSnapshot(
            WorkflowRunResponse run,
            List<ExecutionEventResponse> events
    ) {
    }
}
