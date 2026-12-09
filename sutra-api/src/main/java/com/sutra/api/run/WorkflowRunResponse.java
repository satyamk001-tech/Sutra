package com.sutra.api.run;

import com.sutra.contracts.model.AttemptStatus;
import com.sutra.contracts.model.RetryPolicy;
import com.sutra.contracts.model.RunStatus;
import com.sutra.contracts.model.TaskStatus;
import com.sutra.core.taskengine.TaskAttemptView;
import com.sutra.core.taskengine.TaskView;
import com.sutra.core.taskengine.WorkflowRunView;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * HTTP response representation of a workflow run and its materialized tasks.
 */
public record WorkflowRunResponse(
        UUID id,
        UUID workflowId,
        RunStatus status,
        String triggerType,
        String idempotencyKey,
        JsonNode inputPayload,
        JsonNode outputPayload,
        String failureReason,
        long version,
        Instant createdAt,
        Instant startedAt,
        Instant completedAt,
        Instant cancelledAt,
        List<TaskSummaryResponse> tasks,
        String tenantId,
        String traceparent
) {

    public static WorkflowRunResponse from(WorkflowRunView view) {
        return new WorkflowRunResponse(
                view.id(),
                view.workflowId(),
                view.status(),
                view.triggerType(),
                view.idempotencyKey(),
                view.inputPayload(),
                view.outputPayload(),
                view.failureReason(),
                view.version(),
                view.createdAt(),
                view.startedAt(),
                view.completedAt(),
                view.cancelledAt(),
                view.tasks().stream().map(TaskSummaryResponse::from).toList(),
                view.tenantId(),
                view.traceparent()
        );
    }

    public record TaskSummaryResponse(
            UUID id,
            UUID runId,
            UUID stepId,
            String stepKey,
            String taskType,
            TaskStatus status,
            JsonNode inputPayload,
            JsonNode outputPayload,
            int attemptCount,
            RetryPolicy retryPolicy,
            int remainingDependencies,
            long fencingToken,
            UUID claimedByWorkerId,
            Instant leaseExpiresAt,
            Instant lastHeartbeatAt,
            Instant nextAttemptAt,
            String lastError,
            Instant createdAt,
            Instant startedAt,
            Instant finishedAt,
            Instant updatedAt,
            List<AttemptSummaryResponse> attempts
    ) {
        public static TaskSummaryResponse from(TaskView task) {
            return new TaskSummaryResponse(
                    task.id(),
                    task.runId(),
                    task.stepId(),
                    task.stepKey(),
                    task.taskType(),
                    task.status(),
                    task.inputPayload(),
                    task.outputPayload(),
                    task.attemptCount(),
                    task.retryPolicy(),
                    task.remainingDependencies(),
                    task.fencingToken(),
                    task.claimedByWorkerId(),
                    task.leaseExpiresAt(),
                    task.lastHeartbeatAt(),
                    task.nextAttemptAt(),
                    task.lastError(),
                    task.createdAt(),
                    task.startedAt(),
                    task.finishedAt(),
                    task.updatedAt(),
                    task.attempts().stream().map(AttemptSummaryResponse::from).toList()
            );
        }
    }

    public record AttemptSummaryResponse(
            UUID id,
            int attemptNumber,
            long fencingToken,
            UUID workerId,
            AttemptStatus status,
            Instant startedAt,
            Instant finishedAt,
            Long durationMs,
            String errorMessage
    ) {
        public static AttemptSummaryResponse from(TaskAttemptView attempt) {
            return new AttemptSummaryResponse(
                    attempt.id(),
                    attempt.attemptNumber(),
                    attempt.fencingToken(),
                    attempt.workerId(),
                    attempt.status(),
                    attempt.startedAt(),
                    attempt.finishedAt(),
                    attempt.durationMs(),
                    attempt.errorMessage()
            );
        }
    }
}
