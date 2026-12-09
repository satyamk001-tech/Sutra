package com.sutra.core.workflow;

import java.util.UUID;

/**
 * Public boundary facade for querying registered workflow definitions.
 */
public interface WorkflowCatalogService {

    /**
     * Checks whether a workflow definition with the given identifier exists.
     */
    boolean existsWorkflow(UUID workflowId);

    /**
     * Returns the total number of persisted workflow definitions.
     */
    long countWorkflows();
}
