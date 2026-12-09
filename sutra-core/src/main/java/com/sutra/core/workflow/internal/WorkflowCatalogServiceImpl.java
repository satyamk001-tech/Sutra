package com.sutra.core.workflow.internal;

import com.sutra.contracts.model.RetryPolicy;
import com.sutra.contracts.model.WorkflowStatus;
import com.sutra.core.workflow.DuplicateWorkflowVersionException;
import com.sutra.core.workflow.RegisterWorkflowCommand;
import com.sutra.core.workflow.WorkflowCatalogService;
import com.sutra.core.workflow.WorkflowDefinitionCache;
import com.sutra.core.workflow.WorkflowDefinitionView;
import com.sutra.core.workflow.WorkflowEdgeDefinition;
import com.sutra.core.workflow.WorkflowEdgeView;
import com.sutra.core.workflow.WorkflowInUseException;
import com.sutra.core.workflow.WorkflowNotFoundException;
import com.sutra.core.workflow.WorkflowStepDefinition;
import com.sutra.core.workflow.WorkflowStepView;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Transactional service coordinating DAG validation and immutable workflow definition persistence.
 */
@Service
public class WorkflowCatalogServiceImpl implements WorkflowCatalogService {

    private final WorkflowJpaRepository workflowJpaRepository;
    private final WorkflowDagValidator workflowDagValidator;
    private final Clock clock;
    private final WorkflowDefinitionCache workflowDefinitionCache;

    public WorkflowCatalogServiceImpl(
            WorkflowJpaRepository workflowJpaRepository,
            WorkflowDagValidator workflowDagValidator,
            Clock clock
    ) {
        this(workflowJpaRepository, workflowDagValidator, clock, (WorkflowDefinitionCache) null);
    }

    @Autowired
    public WorkflowCatalogServiceImpl(
            WorkflowJpaRepository workflowJpaRepository,
            WorkflowDagValidator workflowDagValidator,
            Clock clock,
            ObjectProvider<WorkflowDefinitionCache> workflowDefinitionCacheProvider
    ) {
        this(
                workflowJpaRepository,
                workflowDagValidator,
                clock,
                workflowDefinitionCacheProvider != null ? workflowDefinitionCacheProvider.getIfAvailable() : null
        );
    }

    public WorkflowCatalogServiceImpl(
            WorkflowJpaRepository workflowJpaRepository,
            WorkflowDagValidator workflowDagValidator,
            Clock clock,
            WorkflowDefinitionCache workflowDefinitionCache
    ) {
        this.workflowJpaRepository = Objects.requireNonNull(
                workflowJpaRepository, "workflowJpaRepository must not be null");
        this.workflowDagValidator = Objects.requireNonNull(
                workflowDagValidator, "workflowDagValidator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.workflowDefinitionCache = workflowDefinitionCache;
    }

    @Override
    @Transactional
    public WorkflowDefinitionView registerWorkflow(RegisterWorkflowCommand command) {
        workflowDagValidator.validateAndSort(command);

        String workflowName = command.name().trim();
        int resolvedVersion = command.version() != null
                ? command.version()
                : workflowJpaRepository.findMaxVersionByName(workflowName) + 1;

        if (workflowJpaRepository.existsByNameAndVersion(workflowName, resolvedVersion)) {
            throw new DuplicateWorkflowVersionException(workflowName, resolvedVersion);
        }

        Instant now = clock.instant();
        String description = command.description() != null ? command.description().trim() : null;

        WorkflowEntity workflow = new WorkflowEntity(workflowName, resolvedVersion, description, WorkflowStatus.ACTIVE);
        workflow.setCreatedAt(now);
        workflow.setUpdatedAt(now);

        Map<String, WorkflowStepEntity> stepsByKey = new LinkedHashMap<>();
        for (WorkflowStepDefinition stepDef : command.steps()) {
            RetryPolicy policy = stepDef.retryPolicy() != null ? stepDef.retryPolicy() : RetryPolicy.defaults();
            String stepKey = stepDef.stepKey().trim();

            WorkflowStepEntity stepEntity = new WorkflowStepEntity(
                    stepKey,
                    stepDef.name().trim(),
                    stepDef.taskType().trim(),
                    stepDef.defaultConfig(),
                    policy.maxAttempts(),
                    policy.backoffStrategy(),
                    policy.backoffSeconds(),
                    policy.backoffMultiplier(),
                    policy.timeoutSeconds()
            );
            stepEntity.setCreatedAt(now);
            if (stepDef.compensationTaskType() != null && !stepDef.compensationTaskType().isBlank()) {
                stepEntity.setCompensationTaskType(stepDef.compensationTaskType().trim());
            }
            workflow.addStep(stepEntity);
            stepsByKey.put(stepKey, stepEntity);
        }

        for (WorkflowEdgeDefinition edgeDef : command.edges()) {
            WorkflowStepEntity fromStep = stepsByKey.get(edgeDef.fromStepKey().trim());
            WorkflowStepEntity toStep = stepsByKey.get(edgeDef.toStepKey().trim());
            WorkflowEdgeEntity edgeEntity = new WorkflowEdgeEntity(fromStep, toStep);
            edgeEntity.setCreatedAt(now);
            workflow.addEdge(edgeEntity);
        }

        try {
            WorkflowEntity persisted = workflowJpaRepository.saveAndFlush(workflow);
            WorkflowDefinitionView view = toView(persisted);
            if (workflowDefinitionCache != null) {
                workflowDefinitionCache.put(view);
            }
            return view;
        } catch (DataIntegrityViolationException ex) {
            throw new DuplicateWorkflowVersionException(workflowName, resolvedVersion);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowDefinitionView getWorkflow(UUID workflowId) {
        Objects.requireNonNull(workflowId, "workflowId must not be null");
        if (workflowDefinitionCache != null) {
            var cached = workflowDefinitionCache.get(workflowId);
            if (cached.isPresent()) {
                return cached.get();
            }
        }
        WorkflowDefinitionView view = workflowJpaRepository.findWithGraphById(workflowId)
                .map(this::toView)
                .orElseThrow(() -> new WorkflowNotFoundException(workflowId));
        if (workflowDefinitionCache != null) {
            workflowDefinitionCache.put(view);
        }
        return view;
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkflowDefinitionView> listWorkflows(int limit) {
        return listWorkflowsPage(0, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkflowDefinitionView> listWorkflowsPage(int page, int size) {
        int safePage = Math.max(0, page);
        int clampedSize = Math.max(1, Math.min(size, 100));
        return workflowJpaRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(safePage, clampedSize))
                .stream()
                .map(this::toView)
                .toList();
    }

    @Override
    @Transactional
    public WorkflowDefinitionView updateWorkflowDescription(UUID workflowId, String description) {
        Objects.requireNonNull(workflowId, "workflowId must not be null");
        WorkflowEntity entity = workflowJpaRepository.findWithGraphById(workflowId)
                .orElseThrow(() -> new WorkflowNotFoundException(workflowId));
        entity.setDescription(description != null ? description.trim() : null);
        entity.setUpdatedAt(clock.instant());
        WorkflowEntity saved = workflowJpaRepository.saveAndFlush(entity);
        WorkflowDefinitionView view = toView(saved);
        if (workflowDefinitionCache != null) {
            workflowDefinitionCache.evict(workflowId);
            workflowDefinitionCache.put(view);
        }
        return view;
    }

    @Override
    @Transactional
    public void deleteWorkflow(UUID workflowId) {
        Objects.requireNonNull(workflowId, "workflowId must not be null");
        WorkflowEntity entity = workflowJpaRepository.findById(workflowId)
                .orElseThrow(() -> new WorkflowNotFoundException(workflowId));
        try {
            workflowJpaRepository.delete(entity);
            workflowJpaRepository.flush();
            if (workflowDefinitionCache != null) {
                workflowDefinitionCache.evict(workflowId);
            }
        } catch (DataIntegrityViolationException ex) {
            throw new WorkflowInUseException(workflowId);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsWorkflow(UUID workflowId) {
        Objects.requireNonNull(workflowId, "workflowId must not be null");
        return workflowJpaRepository.existsById(workflowId);
    }

    @Override
    @Transactional(readOnly = true)
    public long countWorkflows() {
        return workflowJpaRepository.count();
    }

    @Override
    @Transactional
    public WorkflowDefinitionView archiveWorkflow(UUID workflowId) {
        Objects.requireNonNull(workflowId, "workflowId must not be null");
        WorkflowEntity entity = workflowJpaRepository.findWithGraphById(workflowId)
                .orElseThrow(() -> new WorkflowNotFoundException(workflowId));
        if (entity.getStatus() != WorkflowStatus.ARCHIVED) {
            entity.setStatus(WorkflowStatus.ARCHIVED);
            entity.setUpdatedAt(clock.instant());
            entity = workflowJpaRepository.saveAndFlush(entity);
        }
        WorkflowDefinitionView view = toView(entity);
        if (workflowDefinitionCache != null) {
            workflowDefinitionCache.evict(workflowId);
            workflowDefinitionCache.put(view);
        }
        return view;
    }

    private WorkflowDefinitionView toView(WorkflowEntity entity) {
        List<WorkflowStepView> steps = entity.getSteps().stream()
                .map(step -> new WorkflowStepView(
                        step.getId(),
                        step.getStepKey(),
                        step.getName(),
                        step.getTaskType(),
                        step.getDefaultConfig(),
                        new RetryPolicy(
                                step.getMaxAttempts(),
                                step.getBackoffStrategy(),
                                step.getBackoffSeconds(),
                                step.getBackoffMultiplier(),
                                step.getTimeoutSeconds()
                        ),
                        step.getCreatedAt(),
                        step.getCompensationTaskType()
                ))
                .sorted(Comparator.comparing(WorkflowStepView::stepKey))
                .toList();

        List<WorkflowEdgeView> edges = entity.getEdges().stream()
                .map(edge -> new WorkflowEdgeView(
                        edge.getId(),
                        edge.getFromStep().getId(),
                        edge.getFromStep().getStepKey(),
                        edge.getToStep().getId(),
                        edge.getToStep().getStepKey(),
                        edge.getCreatedAt()
                ))
                .sorted(Comparator.comparing(WorkflowEdgeView::fromStepKey)
                        .thenComparing(WorkflowEdgeView::toStepKey))
                .toList();

        return new WorkflowDefinitionView(
                entity.getId(),
                entity.getName(),
                entity.getVersion(),
                entity.getDescription(),
                entity.getStatus(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                steps,
                edges
        );
    }
}
