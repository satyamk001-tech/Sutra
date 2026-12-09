package com.sutra.core.workflow.internal;

import com.sutra.contracts.model.BackoffStrategy;
import com.sutra.contracts.model.RetryPolicy;
import com.sutra.core.workflow.InvalidWorkflowDefinitionException;
import com.sutra.core.workflow.RegisterWorkflowCommand;
import com.sutra.core.workflow.WorkflowEdgeDefinition;
import com.sutra.core.workflow.WorkflowStepDefinition;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowDagValidatorTest {

    private final WorkflowDagValidator validator = new WorkflowDagValidator();
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void acceptsSingleStepWorkflowWithoutEdges() {
        RegisterWorkflowCommand command = new RegisterWorkflowCommand(
                "single-step",
                1,
                "Single task",
                List.of(step("only-step")),
                List.of()
        );

        assertThat(validator.validateAndSort(command)).containsExactly("only-step");
    }

    @Test
    void acceptsDiamondOrderWorkflowInTopologicalOrder() {
        ObjectNode paymentConfig = jsonMapper.createObjectNode().put("currency", "USD");
        WorkflowStepDefinition payment = new WorkflowStepDefinition(
                "validate-payment",
                "Validate Payment",
                "payment.validate",
                paymentConfig,
                new RetryPolicy(3, BackoffStrategy.FIXED, 2, 1.0, 60)
        );

        RegisterWorkflowCommand command = new RegisterWorkflowCommand(
                "order-workflow",
                1,
                "Order fulfillment DAG",
                List.of(
                        step("send-confirmation"),
                        step("arrange-shipment"),
                        step("reserve-inventory"),
                        step("fraud-check"),
                        payment
                ),
                List.of(
                        edge("validate-payment", "reserve-inventory"),
                        edge("validate-payment", "fraud-check"),
                        edge("reserve-inventory", "arrange-shipment"),
                        edge("fraud-check", "arrange-shipment"),
                        edge("arrange-shipment", "send-confirmation")
                )
        );

        List<String> order = validator.validateAndSort(command);

        assertThat(order).hasSize(5);
        assertThat(order.indexOf("validate-payment")).isLessThan(order.indexOf("reserve-inventory"));
        assertThat(order.indexOf("validate-payment")).isLessThan(order.indexOf("fraud-check"));
        assertThat(order.indexOf("reserve-inventory")).isLessThan(order.indexOf("arrange-shipment"));
        assertThat(order.indexOf("fraud-check")).isLessThan(order.indexOf("arrange-shipment"));
        assertThat(order.indexOf("arrange-shipment")).isLessThan(order.indexOf("send-confirmation"));
    }

    @Test
    void rejectsEmptyGraphAndBlankMetadata() {
        RegisterWorkflowCommand command = new RegisterWorkflowCommand(" ", 0, null, List.of(), List.of());

        assertThatThrownBy(() -> validator.validateAndSort(command))
                .isInstanceOf(InvalidWorkflowDefinitionException.class)
                .satisfies(ex -> assertThat(((InvalidWorkflowDefinitionException) ex).getViolations())
                        .anyMatch(msg -> msg.contains("name must not be blank"))
                        .anyMatch(msg -> msg.contains("version must be >= 1"))
                        .anyMatch(msg -> msg.contains("at least one step")));
    }

    @Test
    void rejectsDuplicateStepKeysAndNonObjectConfig() {
        ArrayNode invalidArrayConfig = jsonMapper.createArrayNode().add("not-an-object");
        RegisterWorkflowCommand command = new RegisterWorkflowCommand(
                "dup-steps",
                1,
                null,
                List.of(
                        new WorkflowStepDefinition("step-a", "Step A", "type.a", invalidArrayConfig, null),
                        step(" step-a ")
                ),
                List.of()
        );

        assertThatThrownBy(() -> validator.validateAndSort(command))
                .isInstanceOf(InvalidWorkflowDefinitionException.class)
                .satisfies(ex -> assertThat(((InvalidWorkflowDefinitionException) ex).getViolations())
                        .anyMatch(msg -> msg.contains("Duplicate stepKey 'step-a'"))
                        .anyMatch(msg -> msg.contains("defaultConfig must be a JSON object")));
    }

    @Test
    void rejectsUnknownStepReferencesSelfLoopsAndDuplicateEdges() {
        RegisterWorkflowCommand command = new RegisterWorkflowCommand(
                "bad-edges",
                1,
                null,
                List.of(step("a"), step("b")),
                List.of(
                        edge("missing-parent", "b"),
                        edge("a", "missing-child"),
                        edge("a", "a"),
                        edge("a", "b"),
                        edge("a", "b")
                )
        );

        assertThatThrownBy(() -> validator.validateAndSort(command))
                .isInstanceOf(InvalidWorkflowDefinitionException.class)
                .satisfies(ex -> assertThat(((InvalidWorkflowDefinitionException) ex).getViolations())
                        .anyMatch(msg -> msg.contains("unknown parent stepKey 'missing-parent'"))
                        .anyMatch(msg -> msg.contains("unknown child stepKey 'missing-child'"))
                        .anyMatch(msg -> msg.contains("Self-loop detected on stepKey 'a'"))
                        .anyMatch(msg -> msg.contains("Duplicate dependency edge (a -> b)")));
    }

    @Test
    void rejectsCyclicGraphsWithKahnDiagnostics() {
        RegisterWorkflowCommand command = new RegisterWorkflowCommand(
                "cyclic-dag",
                1,
                null,
                List.of(step("root"), step("a"), step("b"), step("c")),
                List.of(
                        edge("root", "a"),
                        edge("a", "b"),
                        edge("b", "c"),
                        edge("c", "a")
                )
        );

        assertThatThrownBy(() -> validator.validateAndSort(command))
                .isInstanceOf(InvalidWorkflowDefinitionException.class)
                .satisfies(ex -> assertThat(((InvalidWorkflowDefinitionException) ex).getViolations())
                        .singleElement()
                        .asString()
                        .contains("Cycle detected")
                        .contains("a")
                        .contains("b")
                        .contains("c")
                        .doesNotContain("root"));
    }

    private static WorkflowStepDefinition step(String key) {
        return new WorkflowStepDefinition(key, "Name " + key.trim(), "handler." + key.trim(), null, null);
    }

    private static WorkflowEdgeDefinition edge(String from, String to) {
        return new WorkflowEdgeDefinition(from, to);
    }
}
