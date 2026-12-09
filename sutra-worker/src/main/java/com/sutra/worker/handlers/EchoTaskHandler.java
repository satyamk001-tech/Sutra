package com.sutra.worker.handlers;

import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskHandler;
import com.sutra.contracts.spi.TaskResult;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Built-in {@code noop.echo} handler that validates input JSON and echoes context metadata downstream.
 */
@Component
public class EchoTaskHandler implements TaskHandler {

    private final OrderHandlerSupport support;

    public EchoTaskHandler(JsonMapper jsonMapper) {
        this.support = new OrderHandlerSupport(jsonMapper);
    }

    @Override
    public String taskType() {
        return "noop.echo";
    }

    @Override
    public TaskResult execute(TaskContext context) {
        JsonNode input = support.parseInput(context);
        support.applySimulatedDelayAndFaults(context, input);

        ObjectNode out = support.createObject();
        out.put("status", "ECHOED");
        out.put("stepKey", context.stepKey());
        out.put("attemptNumber", context.attemptNumber());
        out.put("idempotencyKey", context.idempotencyKey());
        out.set("echo", input);
        return TaskResult.success(support.toJson(out));
    }
}
