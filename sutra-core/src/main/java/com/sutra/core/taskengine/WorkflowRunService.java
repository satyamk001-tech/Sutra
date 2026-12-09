package com.sutra.core.taskengine;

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
     * Retrieves all materialized tasks belonging to the specified workflow run.
     */
    List<TaskView> listTasksForRun(UUID runId);
}
