package com.sutra.api.workflow;

import com.sutra.core.workflow.WorkflowCatalogService;
import com.sutra.core.workflow.WorkflowDefinitionView;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.Objects;
import java.util.UUID;

/**
 * REST endpoints for registering and inspecting workflow DAG definitions.
 */
@RestController
@RequestMapping("/api/workflows")
public class WorkflowController {

    private final WorkflowCatalogService workflowCatalogService;

    public WorkflowController(WorkflowCatalogService workflowCatalogService) {
        this.workflowCatalogService = Objects.requireNonNull(
                workflowCatalogService, "workflowCatalogService must not be null");
    }

    @PostMapping
    public ResponseEntity<WorkflowResponse> registerWorkflow(@Valid @RequestBody CreateWorkflowRequest request) {
        WorkflowDefinitionView created = workflowCatalogService.registerWorkflow(request.toCommand());
        URI location = URI.create("/api/workflows/" + created.id());
        return ResponseEntity.created(location).body(WorkflowResponse.from(created));
    }

    @GetMapping("/{workflowId}")
    public ResponseEntity<WorkflowResponse> getWorkflow(@PathVariable UUID workflowId) {
        WorkflowDefinitionView workflow = workflowCatalogService.getWorkflow(workflowId);
        return ResponseEntity.ok(WorkflowResponse.from(workflow));
    }
}
