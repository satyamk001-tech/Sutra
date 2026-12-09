package com.sutra.core.workflow.internal;

import com.sutra.contracts.model.WorkflowStatus;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * JPA aggregate root mapped to the {@code workflows} table.
 */
@Entity
@Table(name = "workflows")
public class WorkflowEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "version", nullable = false)
    private int version = 1;

    @Column(name = "description", columnDefinition = "text")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private WorkflowStatus status = WorkflowStatus.ACTIVE;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @OneToMany(mappedBy = "workflow", cascade = CascadeType.ALL, orphanRemoval = true)
    private Set<WorkflowStepEntity> steps = new LinkedHashSet<>();

    @OneToMany(mappedBy = "workflow", cascade = CascadeType.ALL, orphanRemoval = true)
    private Set<WorkflowEdgeEntity> edges = new LinkedHashSet<>();

    protected WorkflowEntity() {
    }

    public WorkflowEntity(String name, int version, String description) {
        this(name, version, description, WorkflowStatus.ACTIVE);
    }

    public WorkflowEntity(String name, int version, String description, WorkflowStatus status) {
        Instant now = Instant.now();
        this.name = name;
        this.version = version;
        this.description = description;
        this.status = status != null ? status : WorkflowStatus.ACTIVE;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /**
     * Attaches a step to this workflow aggregate and maintains the bidirectional reference.
     */
    public void addStep(WorkflowStepEntity step) {
        step.setWorkflow(this);
        this.steps.add(step);
    }

    /**
     * Attaches a directed dependency edge to this workflow aggregate and maintains the bidirectional reference.
     */
    public void addEdge(WorkflowEdgeEntity edge) {
        edge.setWorkflow(this);
        this.edges.add(edge);
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public int getVersion() {
        return version;
    }

    public void setVersion(int version) {
        this.version = version;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public WorkflowStatus getStatus() {
        return status;
    }

    public void setStatus(WorkflowStatus status) {
        this.status = status != null ? status : WorkflowStatus.ACTIVE;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Set<WorkflowStepEntity> getSteps() {
        return steps;
    }

    public Set<WorkflowEdgeEntity> getEdges() {
        return edges;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof WorkflowEntity other && id != null && id.equals(other.id));
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
