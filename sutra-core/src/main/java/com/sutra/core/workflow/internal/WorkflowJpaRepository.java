package com.sutra.core.workflow.internal;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for structural workflow graph persistence.
 */
public interface WorkflowJpaRepository extends JpaRepository<WorkflowEntity, UUID> {

    @EntityGraph(attributePaths = {"steps", "edges"})
    Optional<WorkflowEntity> findWithGraphById(UUID id);

    @EntityGraph(attributePaths = {"steps", "edges"})
    List<WorkflowEntity> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Optional<WorkflowEntity> findByNameAndVersion(String name, int version);

    boolean existsByNameAndVersion(String name, int version);

    @Query("SELECT COALESCE(MAX(w.version), 0) FROM WorkflowEntity w WHERE w.name = :name")
    int findMaxVersionByName(@Param("name") String name);
}
