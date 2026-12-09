package com.sutra.core.workflow.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * JPA entity mapped to the {@code workflow_edges} table representing a directed DAG dependency.
 */
@Entity
@Table(name = "workflow_edges")
public class WorkflowEdgeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workflow_id", nullable = false)
    private WorkflowEntity workflow;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "from_step_id", nullable = false)
    private WorkflowStepEntity fromStep;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "to_step_id", nullable = false)
    private WorkflowStepEntity toStep;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected WorkflowEdgeEntity() {
    }

    public WorkflowEdgeEntity(WorkflowStepEntity fromStep, WorkflowStepEntity toStep) {
        this(null, fromStep, toStep);
    }

    public WorkflowEdgeEntity(WorkflowEntity workflow, WorkflowStepEntity fromStep, WorkflowStepEntity toStep) {
        this.workflow = workflow;
        this.fromStep = fromStep;
        this.toStep = toStep;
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

    public WorkflowStepEntity getFromStep() {
        return fromStep;
    }

    public void setFromStep(WorkflowStepEntity fromStep) {
        this.fromStep = fromStep;
    }

    public WorkflowStepEntity getToStep() {
        return toStep;
    }

    public void setToStep(WorkflowStepEntity toStep) {
        this.toStep = toStep;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof WorkflowEdgeEntity other && id != null && id.equals(other.id));
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
