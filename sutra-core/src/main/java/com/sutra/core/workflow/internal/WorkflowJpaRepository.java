package com.sutra.core.workflow.internal;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for structural workflow graph persistence.
 */
public interface WorkflowJpaRepository extends JpaRepository<WorkflowEntity, UUID> {

    @EntityGraph(attributePaths = {"steps", "edges"})
    Optional<WorkflowEntity> findWithGraphById(UUID id);

    Optional<WorkflowEntity> findByNameAndVersion(String name, int version);
}
