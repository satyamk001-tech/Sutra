package com.sutra.worker.handlers;

import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskHandler;
import com.sutra.contracts.spi.TaskResult;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Performs risk and fraud scoring in parallel with inventory reservation.
 */
@Component
public class FraudCheckHandler implements TaskHandler {

    private final OrderHandlerSupport support;

    public FraudCheckHandler(JsonMapper jsonMapper) {
        this.support = new OrderHandlerSupport(jsonMapper);
    }

    @Override
    public String taskType() {
        return "fraud.check";
    }

    @Override
    public TaskResult execute(TaskContext context) {
        JsonNode input = support.parseInput(context);
        support.applySimulatedDelayAndFaults(context, input);

        ObjectNode output = support.createObject();
        output.put("riskDecision", "APPROVED");
        output.put("riskScore", 12);
        output.put("idempotencyToken", context.idempotencyKey());
        return TaskResult.success(support.toJson(output));
    }
}
