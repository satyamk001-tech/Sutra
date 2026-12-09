package com.sutra.api.workflow;

import com.sutra.api.web.SutraApiExceptionHandler;
import com.sutra.api.web.SutraSecurityConfig;
import com.sutra.contracts.model.RetryPolicy;
import com.sutra.contracts.model.WorkflowStatus;
import com.sutra.core.workflow.DuplicateWorkflowVersionException;
import com.sutra.core.workflow.InvalidWorkflowDefinitionException;
import com.sutra.core.workflow.WorkflowCatalogService;
import com.sutra.core.workflow.WorkflowDefinitionView;
import com.sutra.core.workflow.WorkflowEdgeView;
import com.sutra.core.workflow.WorkflowInUseException;
import com.sutra.core.workflow.WorkflowNotFoundException;
import com.sutra.core.workflow.WorkflowStepView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = WorkflowController.class)
@Import({SutraApiExceptionHandler.class, SutraSecurityConfig.class})
class WorkflowControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @MockitoBean
    private WorkflowCatalogService workflowCatalogService;

    @Test
    void registersWorkflowAndReturnsCreatedWithLocationHeader() throws Exception {
        UUID workflowId = UUID.randomUUID();
        UUID step1Id = UUID.randomUUID();
        UUID step2Id = UUID.randomUUID();
        UUID edgeId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T06:00:00Z");

        WorkflowDefinitionView view = new WorkflowDefinitionView(
                workflowId,
                "order-workflow",
                1,
                "Order flow",
                WorkflowStatus.ACTIVE,
                now,
                now,
                List.of(
                        new WorkflowStepView(
                                step1Id,
                                "validate-payment",
                                "Validate Payment",
                                "payment.validate",
                                jsonMapper.createObjectNode().put("currency", "USD"),
                                RetryPolicy.defaults(),
                                now
                        ),
                        new WorkflowStepView(
                                step2Id,
                                "reserve-inventory",
                                "Reserve Inventory",
                                "inventory.reserve",
                                jsonMapper.createObjectNode(),
                                RetryPolicy.defaults(),
                                now
                        )
                ),
                List.of(new WorkflowEdgeView(
                        edgeId,
                        step1Id,
                        "validate-payment",
                        step2Id,
                        "reserve-inventory",
                        now
                ))
        );

        when(workflowCatalogService.registerWorkflow(any())).thenReturn(view);

        String body = """
                {
                  "name": "order-workflow",
                  "version": 1,
                  "description": "Order flow",
                  "steps": [
                    {
                      "stepKey": "validate-payment",
                      "name": "Validate Payment",
                      "taskType": "payment.validate",
                      "defaultConfig": { "currency": "USD" }
                    },
                    {
                      "stepKey": "reserve-inventory",
                      "name": "Reserve Inventory",
                      "taskType": "inventory.reserve"
                    }
                  ],
                  "edges": [
                    {
                      "fromStepKey": "validate-payment",
                      "toStepKey": "reserve-inventory"
                    }
                  ]
                }
                """;

        mockMvc.perform(post("/api/workflows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/workflows/" + workflowId))
                .andExpect(jsonPath("$.id").value(workflowId.toString()))
                .andExpect(jsonPath("$.name").value("order-workflow"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.steps.length()").value(2))
                .andExpect(jsonPath("$.edges[0].fromStepKey").value("validate-payment"))
                .andExpect(jsonPath("$.edges[0].toStepKey").value("reserve-inventory"));
    }

    @Test
    void returnsRfc9457ProblemDetailWhenDagValidationFails() throws Exception {
        when(workflowCatalogService.registerWorkflow(any()))
                .thenThrow(new InvalidWorkflowDefinitionException(
                        List.of("Cycle detected in workflow DAG involving steps: a, b")));

        String body = """
                {
                  "name": "cyclic-flow",
                  "steps": [
                    { "stepKey": "a", "name": "A", "taskType": "t.a" },
                    { "stepKey": "b", "name": "B", "taskType": "t.b" }
                  ],
                  "edges": [
                    { "fromStepKey": "a", "toStepKey": "b" },
                    { "fromStepKey": "b", "toStepKey": "a" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/workflows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:invalid-workflow-definition"))
                .andExpect(jsonPath("$.title").value("Invalid workflow definition"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.violations[0]").value("Cycle detected in workflow DAG involving steps: a, b"));
    }

    @Test
    void returnsConflictProblemDetailWhenVersionAlreadyExists() throws Exception {
        when(workflowCatalogService.registerWorkflow(any()))
                .thenThrow(new DuplicateWorkflowVersionException("order-workflow", 1));

        String body = """
                {
                  "name": "order-workflow",
                  "version": 1,
                  "steps": [
                    { "stepKey": "a", "name": "A", "taskType": "t.a" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/workflows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:duplicate-workflow-version"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.workflowName").value("order-workflow"))
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void returnsBeanValidationProblemDetailForEmptySteps() throws Exception {
        String body = """
                {
                  "name": "",
                  "steps": []
                }
                """;

        mockMvc.perform(post("/api/workflows")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:validation-failed"))
                .andExpect(jsonPath("$.violations").value(hasItem("steps: Workflow must contain at least one step")));
    }

    @Test
    void getsWorkflowByIdOrReturnsNotFoundProblemDetail() throws Exception {
        UUID missingId = UUID.randomUUID();
        when(workflowCatalogService.getWorkflow(missingId))
                .thenThrow(new WorkflowNotFoundException(missingId));

        mockMvc.perform(get("/api/workflows/{id}", missingId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:workflow-not-found"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.workflowId").value(missingId.toString()));
    }

    @Test
    void archivesWorkflowDefinitionById() throws Exception {
        UUID workflowId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T11:00:00Z");

        when(workflowCatalogService.archiveWorkflow(workflowId)).thenReturn(new WorkflowDefinitionView(
                workflowId,
                "order-workflow",
                1,
                "Order flow",
                WorkflowStatus.ARCHIVED,
                now.minusSeconds(120),
                now,
                List.of(),
                List.of()
        ));

        mockMvc.perform(post("/api/workflows/{id}/archive", workflowId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(workflowId.toString()))
                .andExpect(jsonPath("$.status").value("ARCHIVED"));
    }

    @Test
    void updatesAndDeletesWorkflowViaV1RoutesAndSanitizesUnhandledExceptions() throws Exception {
        UUID workflowId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-10T01:00:00Z");

        when(workflowCatalogService.updateWorkflowDescription(workflowId, "Updated summary"))
                .thenReturn(new WorkflowDefinitionView(
                        workflowId, "order-workflow", 1, "Updated summary", WorkflowStatus.ACTIVE,
                        now.minusSeconds(60), now, List.of(), List.of()));

        mockMvc.perform(patch("/api/v1/workflows/{id}", workflowId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"Updated summary\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Updated summary"));

        mockMvc.perform(delete("/api/v1/workflows/{id}", workflowId))
                .andExpect(status().isNoContent());
        verify(workflowCatalogService).deleteWorkflow(workflowId);

        UUID busyId = UUID.randomUUID();
        doThrow(new WorkflowInUseException(busyId)).when(workflowCatalogService).deleteWorkflow(busyId);
        mockMvc.perform(delete("/api/v1/workflows/{id}", busyId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:workflow-in-use"));

        UUID crashId = UUID.randomUUID();
        when(workflowCatalogService.getWorkflow(crashId))
                .thenThrow(new IllegalStateException("internal jdbc password leak must stay hidden"));
        mockMvc.perform(get("/api/v1/workflows/{id}", crashId))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.type").value("urn:sutra:problem:internal-error"))
                .andExpect(jsonPath("$.detail").value("An unexpected internal error occurred"));
    }
}
