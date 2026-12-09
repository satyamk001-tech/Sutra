package com.sutra.api.workflow;

import com.sutra.core.workflow.WorkflowCatalogService;
import com.sutra.core.workflow.WorkflowDefinitionView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * REST endpoints for registering and inspecting workflow DAG definitions.
 */
@RestController
@RequestMapping("/api/workflows")
@ConditionalOnProperty(prefix = "sutra.api.modules.workflows", name = "enabled", havingValue = "true", matchIfMissing = true)
@Tag(name = "Workflow Definitions", description = "Register and retrieve versioned workflow DAG definitions")
public class WorkflowController {

    private final WorkflowCatalogService workflowCatalogService;

    public WorkflowController(WorkflowCatalogService workflowCatalogService) {
        this.workflowCatalogService = Objects.requireNonNull(
                workflowCatalogService, "workflowCatalogService must not be null");
    }

    @GetMapping
    @Operation(summary = "List registered workflow DAG definitions")
    public ResponseEntity<List<WorkflowResponse>> listWorkflows(
            @RequestParam(name = "limit", defaultValue = "25") int limit
    ) {
        List<WorkflowResponse> workflows = workflowCatalogService.listWorkflows(limit).stream()
                .map(WorkflowResponse::from)
                .toList();
        return ResponseEntity.ok(workflows);
    }

    @PostMapping
    @Operation(summary = "Register a validated, versioned workflow DAG definition")
    public ResponseEntity<WorkflowResponse> registerWorkflow(@Valid @RequestBody CreateWorkflowRequest request) {
        WorkflowDefinitionView created = workflowCatalogService.registerWorkflow(request.toCommand());
        URI location = URI.create("/api/workflows/" + created.id());
        return ResponseEntity.created(location).body(WorkflowResponse.from(created));
    }

    @GetMapping("/{workflowId}")
    @Operation(summary = "Get workflow definition, steps, edges, and retry policies")
    public ResponseEntity<WorkflowResponse> getWorkflow(@PathVariable UUID workflowId) {
        WorkflowDefinitionView workflow = workflowCatalogService.getWorkflow(workflowId);
        return ResponseEntity.ok(WorkflowResponse.from(workflow));
    }

    @PostMapping("/{workflowId}/archive")
    @Operation(summary = "Archive a workflow definition to prevent new runs")
    public ResponseEntity<WorkflowResponse> archiveWorkflow(@PathVariable UUID workflowId) {
        WorkflowDefinitionView archived = workflowCatalogService.archiveWorkflow(workflowId);
        return ResponseEntity.ok(WorkflowResponse.from(archived));
    }
}
