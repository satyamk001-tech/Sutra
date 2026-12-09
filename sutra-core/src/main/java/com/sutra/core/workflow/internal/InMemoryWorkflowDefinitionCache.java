package com.sutra.core.workflow.internal;

import com.sutra.core.workflow.WorkflowDefinitionCache;
import com.sutra.core.workflow.WorkflowDefinitionView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Bounded in-memory LRU cache for immutable workflow definitions when Redis is not configured.
 */
@Component
@ConditionalOnProperty(prefix = "sutra.cache", name = "enabled", havingValue = "true")
public class InMemoryWorkflowDefinitionCache implements WorkflowDefinitionCache {

    private final Map<UUID, WorkflowDefinitionView> entries;

    public InMemoryWorkflowDefinitionCache(
            @Value("${sutra.cache.max-entries:256}") int maxEntries
    ) {
        int capacity = Math.max(16, maxEntries);
        this.entries = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<UUID, WorkflowDefinitionView> eldest) {
                return size() > capacity;
            }
        });
    }

    @Override
    public Optional<WorkflowDefinitionView> get(UUID workflowId) {
        Objects.requireNonNull(workflowId, "workflowId must not be null");
        return Optional.ofNullable(entries.get(workflowId));
    }

    @Override
    public void put(WorkflowDefinitionView definition) {
        Objects.requireNonNull(definition, "definition must not be null");
        entries.put(definition.id(), definition);
    }

    @Override
    public void evict(UUID workflowId) {
        Objects.requireNonNull(workflowId, "workflowId must not be null");
        entries.remove(workflowId);
    }
}
