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
}
