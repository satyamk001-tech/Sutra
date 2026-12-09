package com.sutra.api.cache;

import com.sutra.core.workflow.WorkflowDefinitionCache;
import com.sutra.core.workflow.WorkflowDefinitionView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Optional Redis-backed {@link WorkflowDefinitionCache} for horizontal control-plane hot-read scaling.
 */
@Component
@Primary
@ConditionalOnProperty(prefix = "sutra.cache.redis", name = "enabled", havingValue = "true")
public class RedisWorkflowDefinitionCache implements WorkflowDefinitionCache {

    private static final Logger log = LoggerFactory.getLogger(RedisWorkflowDefinitionCache.class);
    private static final String KEY_PREFIX = "sutra:workflow:";

    private final StringRedisTemplate redisTemplate;
    private final JsonMapper jsonMapper;
    private final Duration ttl;

    @Autowired
    public RedisWorkflowDefinitionCache(
            StringRedisTemplate redisTemplate,
            JsonMapper jsonMapper,
            @Value("${sutra.cache.ttl:10m}") Duration ttl
    ) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper must not be null");
        this.ttl = (ttl != null && !ttl.isZero() && !ttl.isNegative()) ? ttl : Duration.ofMinutes(10);
    }

    @Override
    public Optional<WorkflowDefinitionView> get(UUID workflowId) {
        Objects.requireNonNull(workflowId, "workflowId must not be null");
        try {
            String json = redisTemplate.opsForValue().get(KEY_PREFIX + workflowId);
            if (json == null || json.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(jsonMapper.readValue(json, WorkflowDefinitionView.class));
        } catch (Exception ex) {
            log.warn("Redis workflow cache get failed for {}: {}", workflowId, ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void put(WorkflowDefinitionView definition) {
        Objects.requireNonNull(definition, "definition must not be null");
        try {
            String json = jsonMapper.writeValueAsString(definition);
            redisTemplate.opsForValue().set(KEY_PREFIX + definition.id(), json, ttl);
        } catch (Exception ex) {
            log.warn("Redis workflow cache put failed for {}: {}", definition.id(), ex.getMessage());
        }
    }

    @Override
    public void evict(UUID workflowId) {
        Objects.requireNonNull(workflowId, "workflowId must not be null");
        try {
            redisTemplate.delete(KEY_PREFIX + workflowId);
        } catch (Exception ex) {
            log.warn("Redis workflow cache evict failed for {}: {}", workflowId, ex.getMessage());
        }
    }
}
