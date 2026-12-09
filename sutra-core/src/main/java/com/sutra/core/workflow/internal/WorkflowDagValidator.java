package com.sutra.core.workflow.internal;

import com.sutra.core.workflow.InvalidWorkflowDefinitionException;
import com.sutra.core.workflow.RegisterWorkflowCommand;
import com.sutra.core.workflow.WorkflowEdgeDefinition;
import com.sutra.core.workflow.WorkflowStepDefinition;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates workflow definition metadata, references, and DAG acyclicity using iterative Kahn topological sort.
 */
@Component
public class WorkflowDagValidator {

    private static final int MAX_WORKFLOW_NAME_LENGTH = 150;
    private static final int MAX_STEP_KEY_LENGTH = 120;
    private static final int MAX_STEP_NAME_LENGTH = 200;
    private static final int MAX_TASK_TYPE_LENGTH = 120;

    /**
     * Validates structural invariants and returns a topological ordering of step keys if acyclic.
     */
    public List<String> validateAndSort(RegisterWorkflowCommand command) {
        if (command == null) {
            throw new InvalidWorkflowDefinitionException(List.of("Workflow definition must not be null"));
        }

        List<String> violations = new ArrayList<>();
        validateHeader(command, violations);

        Set<String> stepKeys = new LinkedHashSet<>();
        validateSteps(command.steps(), stepKeys, violations);
        List<EdgePair> edges = validateEdges(command.edges(), stepKeys, violations);

        if (!violations.isEmpty()) {
            throw new InvalidWorkflowDefinitionException(violations);
        }

        return topologicalSort(stepKeys, edges);
    }

    private void validateHeader(RegisterWorkflowCommand command, List<String> violations) {
        if (command.name() == null || command.name().isBlank()) {
            violations.add("Workflow name must not be blank");
        } else if (command.name().trim().length() > MAX_WORKFLOW_NAME_LENGTH) {
            violations.add("Workflow name must not exceed " + MAX_WORKFLOW_NAME_LENGTH + " characters");
        }

        if (command.version() != null && command.version() < 1) {
            violations.add("Workflow version must be >= 1, got: " + command.version());
        }
    }

    private void validateSteps(
            List<WorkflowStepDefinition> steps,
            Set<String> stepKeys,
            List<String> violations
    ) {
        if (steps.isEmpty()) {
            violations.add("Workflow must contain at least one step (empty graphs are not allowed)");
            return;
        }

        for (int i = 0; i < steps.size(); i++) {
            WorkflowStepDefinition step = steps.get(i);
            if (step == null) {
                violations.add("Step at index " + i + " must not be null");
                continue;
            }

            String key = step.stepKey() != null ? step.stepKey().trim() : "";
            if (key.isEmpty()) {
                violations.add("Step at index " + i + " must have a non-blank stepKey");
            } else if (key.length() > MAX_STEP_KEY_LENGTH) {
                violations.add("Step key '%s' exceeds %d characters".formatted(key, MAX_STEP_KEY_LENGTH));
            } else if (!stepKeys.add(key)) {
                violations.add("Duplicate stepKey '%s'".formatted(key));
            }

            String label = !key.isEmpty() ? "'" + key + "'" : "at index " + i;
            if (step.name() == null || step.name().isBlank()) {
                violations.add("Step " + label + " must have a non-blank name");
            } else if (step.name().trim().length() > MAX_STEP_NAME_LENGTH) {
                violations.add("Step " + label + " name exceeds " + MAX_STEP_NAME_LENGTH + " characters");
            }

            if (step.taskType() == null || step.taskType().isBlank()) {
                violations.add("Step " + label + " must have a non-blank taskType");
            } else if (step.taskType().trim().length() > MAX_TASK_TYPE_LENGTH) {
                violations.add("Step " + label + " taskType exceeds " + MAX_TASK_TYPE_LENGTH + " characters");
            }

            if (step.defaultConfig() != null && !step.defaultConfig().isObject()) {
                violations.add("Step " + label + " defaultConfig must be a JSON object");
            }
        }
    }

    private List<EdgePair> validateEdges(
            List<WorkflowEdgeDefinition> rawEdges,
            Set<String> stepKeys,
            List<String> violations
    ) {
        List<EdgePair> normalized = new ArrayList<>(rawEdges.size());
        Set<EdgePair> seenEdges = new HashSet<>();

        for (int i = 0; i < rawEdges.size(); i++) {
            WorkflowEdgeDefinition edge = rawEdges.get(i);
            if (edge == null) {
                violations.add("Edge at index " + i + " must not be null");
                continue;
            }

            String fromKey = edge.fromStepKey() != null ? edge.fromStepKey().trim() : "";
            String toKey = edge.toStepKey() != null ? edge.toStepKey().trim() : "";

            if (fromKey.isEmpty() || toKey.isEmpty()) {
                violations.add("Edge at index " + i + " must specify both fromStepKey and toStepKey");
                continue;
            }

            boolean fromKnown = stepKeys.contains(fromKey);
            boolean toKnown = stepKeys.contains(toKey);
            if (!fromKnown) {
                violations.add("Edge (%s -> %s) references unknown parent stepKey '%s'"
                        .formatted(fromKey, toKey, fromKey));
            }
            if (!toKnown) {
                violations.add("Edge (%s -> %s) references unknown child stepKey '%s'"
                        .formatted(fromKey, toKey, toKey));
            }
            if (fromKey.equals(toKey)) {
                violations.add("Self-loop detected on stepKey '%s'".formatted(fromKey));
            }

            EdgePair pair = new EdgePair(fromKey, toKey);
            if (!seenEdges.add(pair)) {
                violations.add("Duplicate dependency edge (%s -> %s)".formatted(fromKey, toKey));
            } else if (fromKnown && toKnown && !fromKey.equals(toKey)) {
                normalized.add(pair);
            }
        }

        return normalized;
    }

    private List<String> topologicalSort(Set<String> stepKeys, List<EdgePair> edges) {
        Map<String, List<String>> adjacency = new LinkedHashMap<>();
        Map<String, Integer> inDegree = new LinkedHashMap<>();

        for (String stepKey : stepKeys) {
            adjacency.put(stepKey, new ArrayList<>());
            inDegree.put(stepKey, 0);
        }

        for (EdgePair edge : edges) {
            adjacency.get(edge.fromStepKey()).add(edge.toStepKey());
            inDegree.merge(edge.toStepKey(), 1, Integer::sum);
        }

        Deque<String> queue = new ArrayDeque<>();
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                queue.add(entry.getKey());
            }
        }

        List<String> order = new ArrayList<>(stepKeys.size());
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            order.add(current);
            for (String dependent : adjacency.get(current)) {
                int remaining = inDegree.get(dependent) - 1;
                inDegree.put(dependent, remaining);
                if (remaining == 0) {
                    queue.addLast(dependent);
                }
            }
        }

        if (order.size() != stepKeys.size()) {
            List<String> cycleCandidates = inDegree.entrySet().stream()
                    .filter(entry -> entry.getValue() > 0)
                    .map(Map.Entry::getKey)
                    .toList();
            throw new InvalidWorkflowDefinitionException(List.of(
                    "Cycle detected in workflow DAG involving steps: " + String.join(", ", cycleCandidates)
            ));
        }

        return List.copyOf(order);
    }

    private record EdgePair(String fromStepKey, String toStepKey) {
    }
}
