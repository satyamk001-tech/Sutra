package com.sutra.api.cache;

import com.sutra.contracts.model.WorkflowStatus;
import com.sutra.core.workflow.WorkflowDefinitionView;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisWorkflowDefinitionCacheTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    @SuppressWarnings("unchecked")
    void putsGetsAndEvictsSerializedWorkflowDefinitions() throws Exception {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T12:00:00Z");
        WorkflowDefinitionView view = new WorkflowDefinitionView(
                id, "order-workflow", 1, "flow", WorkflowStatus.ACTIVE, now, now, List.of(), List.of()
        );
        String serialized = jsonMapper.writeValueAsString(view);
        when(valueOps.get("sutra:workflow:" + id)).thenReturn(serialized);

        RedisWorkflowDefinitionCache cache = new RedisWorkflowDefinitionCache(
                redisTemplate, jsonMapper, Duration.ofMinutes(5));

        cache.put(view);
        verify(valueOps).set(eq("sutra:workflow:" + id), eq(serialized), eq(Duration.ofMinutes(5)));

        assertThat(cache.get(id)).isPresent().get().extracting(WorkflowDefinitionView::name).isEqualTo("order-workflow");

        cache.evict(id);
        verify(redisTemplate).delete("sutra:workflow:" + id);
    }
}
