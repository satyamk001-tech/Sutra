package com.sutra.core.workflow.internal;

import com.sutra.contracts.model.BackoffStrategy;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Instant;
import java.util.UUID;

/**
 * JPA entity mapped to the {@code workflow_steps} table.
 */
@Entity
@Table(name = "workflow_steps")
public class WorkflowStepEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workflow_id", nullable = false)
    private WorkflowEntity workflow;

    @Column(name = "step_key", nullable = false, length = 120)
    private String stepKey;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "task_type", nullable = false, length = 120)
    private String taskType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "default_config", columnDefinition = "jsonb", nullable = false)
    private JsonNode defaultConfig = JsonNodeFactory.instance.objectNode();

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts = 3;

    @Enumerated(EnumType.STRING)
    @Column(name = "backoff_strategy", nullable = false, length = 24)
    private BackoffStrategy backoffStrategy = BackoffStrategy.EXPONENTIAL;

    @Column(name = "backoff_seconds", nullable = false)
    private int backoffSeconds = 5;

    @Column(name = "backoff_multiplier", nullable = false)
    private double backoffMultiplier = 2.0;

    @Column(name = "timeout_seconds", nullable = false)
    private int timeoutSeconds = 300;

    @Column(name = "compensation_task_type", length = 120)
    private String compensationTaskType;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected WorkflowStepEntity() {
    }

    public WorkflowStepEntity(String stepKey, String name, String taskType, JsonNode defaultConfig) {
        this(stepKey, name, taskType, defaultConfig, 3, BackoffStrategy.EXPONENTIAL, 5, 2.0, 300);
    }

    public WorkflowStepEntity(
        String stepKey,
        String name,
        String taskType,
        JsonNode defaultConfig,
        int maxAttempts,
        BackoffStrategy backoffStrategy,
        int backoffSeconds,
        double backoffMultiplier,
        int timeoutSeconds
    ) {
        this.stepKey = stepKey;
        this.name = name;
        this.taskType = taskType;
        this.defaultConfig = defaultConfig != null ? defaultConfig : JsonNodeFactory.instance.objectNode();
        this.maxAttempts = maxAttempts;
        this.backoffStrategy = backoffStrategy != null ? backoffStrategy : BackoffStrategy.EXPONENTIAL;
        this.backoffSeconds = backoffSeconds;
        this.backoffMultiplier = backoffMultiplier;
        this.timeoutSeconds = timeoutSeconds;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public WorkflowEntity getWorkflow() {
        return workflow;
    }

    public void setWorkflow(WorkflowEntity workflow) {
        this.workflow = workflow;
    }

    public String getStepKey() {
        return stepKey;
    }

    public void setStepKey(String stepKey) {
        this.stepKey = stepKey;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getTaskType() {
        return taskType;
    }

    public void setTaskType(String taskType) {
        this.taskType = taskType;
    }

    public JsonNode getDefaultConfig() {
        return defaultConfig;
    }

    public void setDefaultConfig(JsonNode defaultConfig) {
        this.defaultConfig = defaultConfig != null ? defaultConfig : JsonNodeFactory.instance.objectNode();
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public BackoffStrategy getBackoffStrategy() {
        return backoffStrategy;
    }

    public void setBackoffStrategy(BackoffStrategy backoffStrategy) {
        this.backoffStrategy = backoffStrategy != null ? backoffStrategy : BackoffStrategy.EXPONENTIAL;
    }

    public int getBackoffSeconds() {
        return backoffSeconds;
    }

    public void setBackoffSeconds(int backoffSeconds) {
        this.backoffSeconds = backoffSeconds;
    }

    public double getBackoffMultiplier() {
        return backoffMultiplier;
    }

    public void setBackoffMultiplier(double backoffMultiplier) {
        this.backoffMultiplier = backoffMultiplier;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public String getCompensationTaskType() {
        return compensationTaskType;
    }

    public void setCompensationTaskType(String compensationTaskType) {
        this.compensationTaskType = compensationTaskType;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof WorkflowStepEntity other && id != null && id.equals(other.id));
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
