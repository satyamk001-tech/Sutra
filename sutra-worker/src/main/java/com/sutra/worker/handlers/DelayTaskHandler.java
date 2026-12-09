package com.sutra.worker.handlers;

import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskExecutionException;
import com.sutra.contracts.spi.TaskHandler;
import com.sutra.contracts.spi.TaskResult;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Built-in {@code delay.wait} handler for bounded cooperative step delays in custom DAG pipelines.
 */
@Component
public class DelayTaskHandler implements TaskHandler {

    static final long MAX_DELAY_MS = 300_000L;
    private static final long DEFAULT_DELAY_MS = 1_000L;

    private final OrderHandlerSupport support;

    public DelayTaskHandler(JsonMapper jsonMapper) {
        this.support = new OrderHandlerSupport(jsonMapper);
    }

    @Override
    public String taskType() {
        return "delay.wait";
    }

    @Override
    public TaskResult execute(TaskContext context) {
        JsonNode input = support.parseInput(context);
        support.applySimulatedDelayAndFaults(context, input);

        long durationMs = input.has("durationMs")
                ? input.path("durationMs").asLong(DEFAULT_DELAY_MS)
                : input.path("delayMs").asLong(DEFAULT_DELAY_MS);
        if (durationMs < 0L || durationMs > MAX_DELAY_MS) {
            throw new TaskExecutionException(
                    "delay.wait durationMs must be between 0 and " + MAX_DELAY_MS + " ms (got " + durationMs + ")",
                    false
            );
        }

        if (durationMs > 0L) {
            try {
                Thread.sleep(durationMs);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new TaskExecutionException("delay.wait interrupted before completion", ex, true);
            }
        }

        ObjectNode out = support.createObject();
        out.put("status", "COMPLETED");
        out.put("stepKey", context.stepKey());
        out.put("waitedMs", durationMs);
        return TaskResult.success(support.toJson(out));
    }
}
