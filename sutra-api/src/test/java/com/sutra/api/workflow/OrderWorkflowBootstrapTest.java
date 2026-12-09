package com.sutra.api.workflow;

import com.sutra.contracts.model.WorkflowStatus;
import com.sutra.core.workflow.RegisterWorkflowCommand;
import com.sutra.core.workflow.WorkflowCatalogService;
import com.sutra.core.workflow.WorkflowDefinitionView;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderWorkflowBootstrapTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void seedsDefaultOrderWorkflowWhenCatalogIsEmpty() {
        WorkflowCatalogService catalog = mock(WorkflowCatalogService.class);
        when(catalog.listWorkflows(1)).thenReturn(List.of());
        when(catalog.registerWorkflow(any())).thenReturn(new WorkflowDefinitionView(
                UUID.randomUUID(),
                "order-workflow",
                1,
                "desc",
                WorkflowStatus.ACTIVE,
                Instant.now(),
                Instant.now(),
                List.of(),
                List.of()
        ));

        OrderWorkflowBootstrap bootstrap = new OrderWorkflowBootstrap(catalog, jsonMapper);
        bootstrap.seedIfEmpty();

        ArgumentCaptor<RegisterWorkflowCommand> captor = ArgumentCaptor.forClass(RegisterWorkflowCommand.class);
        verify(catalog).registerWorkflow(captor.capture());
        assertThat(captor.getValue().name()).isEqualTo("order-workflow");
        assertThat(captor.getValue().steps()).hasSize(5);
        assertThat(captor.getValue().edges()).hasSize(5);
    }

    @Test
    void skipsBootstrapWhenWorkflowsAlreadyExist() {
        WorkflowCatalogService catalog = mock(WorkflowCatalogService.class);
        when(catalog.listWorkflows(1)).thenReturn(List.of(new WorkflowDefinitionView(
                UUID.randomUUID(),
                "existing",
                1,
                null,
                WorkflowStatus.ACTIVE,
                Instant.now(),
                Instant.now(),
                List.of(),
                List.of()
        )));

        OrderWorkflowBootstrap bootstrap = new OrderWorkflowBootstrap(catalog, jsonMapper);
        bootstrap.seedIfEmpty();

        verify(catalog, never()).registerWorkflow(any());
    }
}
