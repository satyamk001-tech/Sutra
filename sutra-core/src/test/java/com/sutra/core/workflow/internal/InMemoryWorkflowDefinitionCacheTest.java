package com.sutra.core.workflow.internal;

import com.sutra.contracts.model.WorkflowStatus;
import com.sutra.core.workflow.WorkflowDefinitionView;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryWorkflowDefinitionCacheTest {

    @Test
    void cachesAndEvictsWorkflowDefinitions() {
        InMemoryWorkflowDefinitionCache cache = new InMemoryWorkflowDefinitionCache(32);
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T12:00:00Z");
        WorkflowDefinitionView view = new WorkflowDefinitionView(
                id, "order-workflow", 1, "flow", WorkflowStatus.ACTIVE, now, now, List.of(), List.of()
        );

        assertThat(cache.get(id)).isEmpty();
        cache.put(view);
        assertThat(cache.get(id)).contains(view);
        cache.evict(id);
        assertThat(cache.get(id)).isEmpty();
    }
}
