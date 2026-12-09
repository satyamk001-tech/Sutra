package com.sutra.api.workflow;

import com.sutra.contracts.model.BackoffStrategy;
import com.sutra.contracts.model.RetryPolicy;
import com.sutra.core.workflow.RegisterWorkflowCommand;
import com.sutra.core.workflow.WorkflowEdgeDefinition;
import com.sutra.core.workflow.WorkflowStepDefinition;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * HTTP request payload for registering a new immutable workflow definition version.
 */
public record CreateWorkflowRequest(
        @NotBlank(message = "Workflow name must not be blank")
        @Size(max = 150, message = "Workflow name must not exceed 150 characters")
        String name,

        @Min(value = 1, message = "Workflow version must be >= 1")
        Integer version,

        String description,

        @NotEmpty(message = "Workflow must contain at least one step")
        List<@Valid StepRequest> steps,

        List<@Valid EdgeRequest> edges
) {

    public RegisterWorkflowCommand toCommand() {
        List<WorkflowStepDefinition> stepDefs = steps == null
                ? List.of()
                : steps.stream().map(StepRequest::toDefinition).toList();
        List<WorkflowEdgeDefinition> edgeDefs = edges == null
                ? List.of()
                : edges.stream().map(EdgeRequest::toDefinition).toList();
        return new RegisterWorkflowCommand(name, version, description, stepDefs, edgeDefs);
    }

    public record StepRequest(
            @NotBlank(message = "Step key must not be blank")
            @Size(max = 120, message = "Step key must not exceed 120 characters")
            String stepKey,

            @NotBlank(message = "Step name must not be blank")
            @Size(max = 200, message = "Step name must not exceed 200 characters")
            String name,

            @NotBlank(message = "Task type must not be blank")
            @Size(max = 120, message = "Task type must not exceed 120 characters")
            String taskType,

            JsonNode defaultConfig,

            @Valid
            RetryPolicyRequest retryPolicy,

            @Size(max = 120, message = "Compensation task type must not exceed 120 characters")
            String compensationTaskType
    ) {
        public WorkflowStepDefinition toDefinition() {
            return new WorkflowStepDefinition(
                    stepKey,
                    name,
                    taskType,
                    defaultConfig,
                    retryPolicy != null ? retryPolicy.toRetryPolicy() : RetryPolicy.defaults(),
                    compensationTaskType
            );
        }
    }

    public record RetryPolicyRequest(
            Integer maxAttempts,
            BackoffStrategy backoffStrategy,
            Integer backoffSeconds,
            Double backoffMultiplier,
            Integer timeoutSeconds
    ) {
        public RetryPolicy toRetryPolicy() {
            RetryPolicy defaults = RetryPolicy.defaults();
            return new RetryPolicy(
                    maxAttempts != null ? maxAttempts : defaults.maxAttempts(),
                    backoffStrategy != null ? backoffStrategy : defaults.backoffStrategy(),
                    backoffSeconds != null ? backoffSeconds : defaults.backoffSeconds(),
                    backoffMultiplier != null ? backoffMultiplier : defaults.backoffMultiplier(),
                    timeoutSeconds != null ? timeoutSeconds : defaults.timeoutSeconds()
            );
        }
    }

    public record EdgeRequest(
            @NotBlank(message = "Edge fromStepKey must not be blank")
            String fromStepKey,

            @NotBlank(message = "Edge toStepKey must not be blank")
            String toStepKey
    ) {
        public WorkflowEdgeDefinition toDefinition() {
            return new WorkflowEdgeDefinition(fromStepKey, toStepKey);
        }
    }
}
