package com.sutra.api.workflow;

import com.sutra.contracts.model.RetryPolicy;
import com.sutra.contracts.model.WorkflowStatus;
import com.sutra.core.workflow.WorkflowDefinitionView;
import com.sutra.core.workflow.WorkflowEdgeView;
import com.sutra.core.workflow.WorkflowStepView;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * HTTP response representation of a registered workflow definition and its DAG edges.
 */
public record WorkflowResponse(
        UUID id,
        String name,
        int version,
        String description,
        WorkflowStatus status,
        Instant createdAt,
        Instant updatedAt,
        List<StepResponse> steps,
        List<EdgeResponse> edges
) {

    public static WorkflowResponse from(WorkflowDefinitionView view) {
        return new WorkflowResponse(
                view.id(),
                view.name(),
                view.version(),
                view.description(),
                view.status(),
                view.createdAt(),
                view.updatedAt(),
                view.steps().stream().map(StepResponse::from).toList(),
                view.edges().stream().map(EdgeResponse::from).toList()
        );
    }

    public record StepResponse(
            UUID id,
            String stepKey,
            String name,
            String taskType,
            JsonNode defaultConfig,
            RetryPolicy retryPolicy,
            Instant createdAt,
            String compensationTaskType
    ) {
        public static StepResponse from(WorkflowStepView step) {
            return new StepResponse(
                    step.id(),
                    step.stepKey(),
                    step.name(),
                    step.taskType(),
                    step.defaultConfig(),
                    step.retryPolicy(),
                    step.createdAt(),
                    step.compensationTaskType()
            );
        }
    }

    public record EdgeResponse(
            UUID id,
            UUID fromStepId,
            String fromStepKey,
            UUID toStepId,
            String toStepKey,
            Instant createdAt
    ) {
        public static EdgeResponse from(WorkflowEdgeView edge) {
            return new EdgeResponse(
                    edge.id(),
                    edge.fromStepId(),
                    edge.fromStepKey(),
                    edge.toStepId(),
                    edge.toStepKey(),
                    edge.createdAt()
            );
        }
    }
}
