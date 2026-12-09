package com.sutra.worker.handlers;

import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskExecutionException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Objects;

/**
 * Shared payload parsing and fault/delay simulation helpers for Order Workflow task handlers.
 */
final class OrderHandlerSupport {

    private final JsonMapper jsonMapper;

    OrderHandlerSupport(JsonMapper jsonMapper) {
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper must not be null");
    }

    JsonNode parseInput(TaskContext context) {
        String raw = context.inputPayloadJson();
        if (raw == null || raw.isBlank()) {
            return jsonMapper.createObjectNode();
        }
        return jsonMapper.readTree(raw);
    }

    void applySimulatedDelayAndFaults(TaskContext context, JsonNode input) {
        long delayMs = input.path("simulateDelayMs").asLong(0L);
        if (delayMs > 0L) {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new TaskExecutionException("Task execution interrupted while waiting", ex, true);
            }
        }

        String failStep = input.path("failOnStep").asString("");
        if (context.stepKey().equals(failStep) || input.path("simulateFailure").asBoolean(false)) {
            boolean retryable = input.path("retryable").asBoolean(true);
            throw new TaskExecutionException(
                    "Simulated failure on step '" + context.stepKey() + "' attempt " + context.attemptNumber(),
                    retryable
            );
        }
    }

    ObjectNode createObject() {
        return jsonMapper.createObjectNode();
    }

    String toJson(ObjectNode node) {
        return jsonMapper.writeValueAsString(node);
    }
}
