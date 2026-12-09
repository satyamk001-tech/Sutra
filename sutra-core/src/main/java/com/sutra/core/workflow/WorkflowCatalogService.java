package com.sutra.core.workflow;

import java.util.List;
import java.util.UUID;

/**
 * Public boundary facade for registering and querying workflow definitions.
 */
public interface WorkflowCatalogService {

    /**
     * Validates the workflow DAG via iterative topological sort and persists an immutable definition version.
     */
    WorkflowDefinitionView registerWorkflow(RegisterWorkflowCommand command);

    /**
     * Loads a registered workflow definition along with its steps and directed dependency edges.
     */
    WorkflowDefinitionView getWorkflow(UUID workflowId);

    /**
     * Lists recently registered workflow definitions with their steps and edges.
     */
    List<WorkflowDefinitionView> listWorkflows(int limit);

    /**
     * Checks whether a workflow definition with the given identifier exists.
     */
    boolean existsWorkflow(UUID workflowId);

    /**
     * Returns the total number of persisted workflow definitions.
     */
    long countWorkflows();

    /**
     * Transitions a workflow definition to {@code ARCHIVED} so new runs cannot be launched against it.
     */
    default WorkflowDefinitionView archiveWorkflow(UUID workflowId) {
        throw new UnsupportedOperationException("archiveWorkflow is not implemented");
    }

    default List<WorkflowDefinitionView> listWorkflowsPage(int page, int size) {
        return listWorkflows(size);
    }

    default WorkflowDefinitionView updateWorkflowDescription(UUID workflowId, String description) {
        throw new UnsupportedOperationException("updateWorkflowDescription is not implemented");
    }

    default void deleteWorkflow(UUID workflowId) {
        throw new UnsupportedOperationException("deleteWorkflow is not implemented");
    }
}
