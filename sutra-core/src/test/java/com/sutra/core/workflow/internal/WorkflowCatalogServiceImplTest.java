package com.sutra.core.workflow.internal;

import com.sutra.contracts.model.BackoffStrategy;
import com.sutra.contracts.model.RetryPolicy;
import com.sutra.contracts.model.WorkflowStatus;
import com.sutra.core.workflow.DuplicateWorkflowVersionException;
import com.sutra.core.workflow.RegisterWorkflowCommand;
import com.sutra.core.workflow.WorkflowDefinitionView;
import com.sutra.core.workflow.WorkflowEdgeDefinition;
import com.sutra.core.workflow.WorkflowInUseException;
import com.sutra.core.workflow.WorkflowNotFoundException;
import com.sutra.core.workflow.WorkflowStepDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkflowCatalogServiceImplTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-09T06:00:00Z");

    @Mock
    private WorkflowJpaRepository workflowJpaRepository;

    private WorkflowCatalogServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new WorkflowCatalogServiceImpl(
                workflowJpaRepository,
                new WorkflowDagValidator(),
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void registersNextImmutableVersionWhenVersionIsOmitted() {
        RegisterWorkflowCommand command = new RegisterWorkflowCommand(
                "order-workflow",
                null,
                "Order flow",
                List.of(
                        new WorkflowStepDefinition("step-1", "Step 1", "task.one", null, null),
                        new WorkflowStepDefinition(
                                "step-2",
                                "Step 2",
                                "task.two",
                                null,
                                new RetryPolicy(5, BackoffStrategy.FIXED, 10, 1.0, 90)
                        )
                ),
                List.of(new WorkflowEdgeDefinition("step-1", "step-2"))
        );

        when(workflowJpaRepository.findMaxVersionByName("order-workflow")).thenReturn(2);
        when(workflowJpaRepository.existsByNameAndVersion("order-workflow", 3)).thenReturn(false);
        when(workflowJpaRepository.saveAndFlush(any(WorkflowEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        WorkflowDefinitionView view = service.registerWorkflow(command);

        assertThat(view.name()).isEqualTo("order-workflow");
        assertThat(view.version()).isEqualTo(3);
        assertThat(view.status()).isEqualTo(WorkflowStatus.ACTIVE);
        assertThat(view.createdAt()).isEqualTo(FIXED_NOW);
        assertThat(view.steps()).hasSize(2);
        assertThat(view.steps().get(0).retryPolicy()).isEqualTo(RetryPolicy.defaults());
        assertThat(view.steps().get(1).retryPolicy())
                .isEqualTo(new RetryPolicy(5, BackoffStrategy.FIXED, 10, 1.0, 90));
        assertThat(view.edges()).hasSize(1);
        assertThat(view.edges().getFirst().fromStepKey()).isEqualTo("step-1");
        assertThat(view.edges().getFirst().toStepKey()).isEqualTo("step-2");
    }

    @Test
    void rejectsDuplicateExplicitVersion() {
        RegisterWorkflowCommand command = new RegisterWorkflowCommand(
                "order-workflow",
                1,
                null,
                List.of(new WorkflowStepDefinition("step-1", "Step 1", "task.one", null, null)),
                List.of()
        );

        when(workflowJpaRepository.existsByNameAndVersion("order-workflow", 1)).thenReturn(true);

        assertThatThrownBy(() -> service.registerWorkflow(command))
                .isInstanceOf(DuplicateWorkflowVersionException.class)
                .hasMessageContaining("version 1 already exists");
    }

    @Test
    void translatesConcurrentUniqueConstraintViolationToDuplicateWorkflowVersion() {
        RegisterWorkflowCommand command = new RegisterWorkflowCommand(
                "order-workflow",
                1,
                null,
                List.of(new WorkflowStepDefinition("step-1", "Step 1", "task.one", null, null)),
                List.of()
        );

        when(workflowJpaRepository.existsByNameAndVersion("order-workflow", 1)).thenReturn(false);
        when(workflowJpaRepository.saveAndFlush(any(WorkflowEntity.class)))
                .thenThrow(new DataIntegrityViolationException("uq_workflows_name_version"));

        assertThatThrownBy(() -> service.registerWorkflow(command))
                .isInstanceOf(DuplicateWorkflowVersionException.class);
    }

    @Test
    void getWorkflowThrowsNotFoundWhenMissing() {
        UUID missingId = UUID.randomUUID();
        when(workflowJpaRepository.findWithGraphById(missingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getWorkflow(missingId))
                .isInstanceOf(WorkflowNotFoundException.class)
                .hasMessageContaining(missingId.toString());

        verify(workflowJpaRepository).findWithGraphById(missingId);
    }

    @Test
    void archivesActiveWorkflowAndRemainsIdempotentWhenAlreadyArchived() {
        UUID workflowId = UUID.randomUUID();
        WorkflowEntity entity = new WorkflowEntity("order-workflow", 1, "Order flow", WorkflowStatus.ACTIVE);
        entity.setUpdatedAt(FIXED_NOW.minusSeconds(60));

        when(workflowJpaRepository.findWithGraphById(workflowId)).thenReturn(Optional.of(entity));
        when(workflowJpaRepository.saveAndFlush(entity)).thenReturn(entity);

        WorkflowDefinitionView first = service.archiveWorkflow(workflowId);
        WorkflowDefinitionView second = service.archiveWorkflow(workflowId);

        assertThat(first.status()).isEqualTo(WorkflowStatus.ARCHIVED);
        assertThat(first.updatedAt()).isEqualTo(FIXED_NOW);
        assertThat(second.status()).isEqualTo(WorkflowStatus.ARCHIVED);
        verify(workflowJpaRepository).saveAndFlush(entity);
    }

    @Test
    void updatesWorkflowDescriptionAndPersistsTimestamp() {
        UUID workflowId = UUID.randomUUID();
        WorkflowEntity entity = new WorkflowEntity("order-workflow", 1, "Old description", WorkflowStatus.ACTIVE);
        when(workflowJpaRepository.findWithGraphById(workflowId)).thenReturn(Optional.of(entity));
        when(workflowJpaRepository.saveAndFlush(entity)).thenReturn(entity);

        WorkflowDefinitionView updated = service.updateWorkflowDescription(workflowId, "New description");

        assertThat(updated.description()).isEqualTo("New description");
        assertThat(updated.updatedAt()).isEqualTo(FIXED_NOW);
        verify(workflowJpaRepository).saveAndFlush(entity);
    }

    @Test
    void deletesUnreferencedWorkflowAndTranslatesForeignKeyViolationToWorkflowInUse() {
        UUID freeId = UUID.randomUUID();
        WorkflowEntity freeEntity = new WorkflowEntity("free-workflow", 1, null, WorkflowStatus.ACTIVE);
        when(workflowJpaRepository.findById(freeId)).thenReturn(Optional.of(freeEntity));

        service.deleteWorkflow(freeId);
        verify(workflowJpaRepository).delete(freeEntity);
        verify(workflowJpaRepository).flush();

        UUID inUseId = UUID.randomUUID();
        WorkflowEntity inUseEntity = new WorkflowEntity("busy-workflow", 1, null, WorkflowStatus.ACTIVE);
        when(workflowJpaRepository.findById(inUseId)).thenReturn(Optional.of(inUseEntity));
        org.mockito.Mockito.doThrow(new DataIntegrityViolationException("fk_runs_workflow"))
                .when(workflowJpaRepository).flush();

        assertThatThrownBy(() -> service.deleteWorkflow(inUseId))
                .isInstanceOf(WorkflowInUseException.class);
    }
}
