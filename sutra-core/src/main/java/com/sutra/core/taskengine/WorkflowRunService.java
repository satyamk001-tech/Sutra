package com.sutra.core.taskengine;

import com.sutra.contracts.model.RunStatus;

import java.util.List;
import java.util.UUID;

/**
 * Public boundary facade for starting and querying workflow runs and materialized tasks.
 */
public interface WorkflowRunService {

    /**
     * Atomically snapshots workflow steps and edges into concrete tasks and dependencies, respecting idempotency keys.
     */
    StartWorkflowRunResult startRun(StartWorkflowRunCommand command);

    /**
     * Retrieves a workflow run and its tasks by run identifier.
     */
    WorkflowRunView getRun(UUID runId);

    /**
     * Lists recent workflow runs ordered newest-first.
     */
    List<WorkflowRunView> listRecentRuns(int limit);

    /**
     * Lists recent workflow runs ordered newest-first, optionally filtered by status and workflow definition id.
     */
    default List<WorkflowRunView> listRecentRuns(int limit, RunStatus status, UUID workflowId) {
        return listRecentRuns(limit);
    }

    /**
     * Lists recent workflow runs ordered newest-first, optionally filtered by status, workflow id, and tenant id.
     */
    default List<WorkflowRunView> listRecentRuns(int limit, RunStatus status, UUID workflowId, String tenantId) {
        return listRecentRuns(limit, status, workflowId);
    }

    /**
     * Retrieves all materialized tasks belonging to the specified workflow run.
     */
    List<TaskView> listTasksForRun(UUID runId);

    /**
     * Resets a terminal {@code FAILED} task to {@code READY}, reverts eligible {@code UPSTREAM_FAILED}
     * descendants to {@code PENDING}, and reopens a {@code FAILED} run to {@code RUNNING}.
     */
    TaskView manualRetryTask(UUID taskId);

    /**
     * Cooperatively cancels an active workflow run, immediately cancelling unclaimed tasks and signalling
     * running tasks to abort on heartbeat renewal.
     */
    WorkflowRunView cancelRun(UUID runId);

    /**
     * Triggers an idempotent Saga compensation run for a terminal {@code FAILED} or {@code CANCELLED} run
     * by scheduling compensation tasks in reverse order for all {@code SUCCEEDED} steps declaring
     * a {@code compensationTaskType}.
     */
    default StartWorkflowRunResult compensateRun(UUID runId) {
        throw new UnsupportedOperationException("compensateRun is not implemented");
    }

    /**
     * Tenant-scoped lookup enforcing {@code callerTenantId} ownership to prevent cross-tenant IDOR.
     */
    default WorkflowRunView getRunForTenant(UUID runId, String callerTenantId) {
        WorkflowRunView run = getRun(runId);
        if (run != null && callerTenantId != null && !callerTenantId.equals(run.tenantId())) {
            throw new WorkflowRunNotFoundException(runId);
        }
        return run;
    }

    default List<TaskView> listTasksForRunForTenant(UUID runId, String callerTenantId) {
        WorkflowRunView run = getRun(runId);
        if (run != null && callerTenantId != null && !callerTenantId.equals(run.tenantId())) {
            throw new WorkflowRunNotFoundException(runId);
        }
        return listTasksForRun(runId);
    }

    default TaskView manualRetryTaskForTenant(UUID taskId, String callerTenantId) {
        TaskView retried = manualRetryTask(taskId);
        if (retried != null) {
            WorkflowRunView run = getRun(retried.runId());
            if (run != null && callerTenantId != null && !callerTenantId.equals(run.tenantId())) {
                throw new TaskNotFoundException(taskId);
            }
        }
        return retried;
    }

    default WorkflowRunView cancelRunForTenant(UUID runId, String callerTenantId) {
        WorkflowRunView run = getRun(runId);
        if (run != null && callerTenantId != null && !callerTenantId.equals(run.tenantId())) {
            throw new WorkflowRunNotFoundException(runId);
        }
        return cancelRun(runId);
    }

    default StartWorkflowRunResult compensateRunForTenant(UUID runId, String callerTenantId) {
        WorkflowRunView run = getRun(runId);
        if (run != null && callerTenantId != null && !callerTenantId.equals(run.tenantId())) {
            throw new WorkflowRunNotFoundException(runId);
        }
        return compensateRun(runId);
    }

    default List<WorkflowRunView> listRunsPage(
            int page,
            int size,
            RunStatus status,
            UUID workflowId,
            String tenantId
    ) {
        return listRecentRuns(size, status, workflowId, tenantId);
    }

    default long countRuns(RunStatus status, UUID workflowId, String tenantId) {
        return 0L;
    }

    default List<TaskView> listDeadLetterTasks(int page, int size, String tenantId) {
        return List.of();
    }

    default long countDeadLetterTasks(String tenantId) {
        return 0L;
    }
}
