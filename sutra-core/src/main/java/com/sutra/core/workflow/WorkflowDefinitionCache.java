package com.sutra.core.workflow;

import java.util.Optional;
import java.util.UUID;

/**
 * Optional hot-read cache SPI for immutable workflow definitions.
 */
public interface WorkflowDefinitionCache {

    Optional<WorkflowDefinitionView> get(UUID workflowId);

    void put(WorkflowDefinitionView definition);

    void evict(UUID workflowId);
}
