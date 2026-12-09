package com.sutra.worker.handlers;

import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskHandler;
import com.sutra.contracts.spi.TaskResult;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Validates payment authorization idempotently using {@code context.idempotencyKey()}.
 */
@Component
public class ValidatePaymentHandler implements TaskHandler {

    private final OrderHandlerSupport support;

    public ValidatePaymentHandler(JsonMapper jsonMapper) {
        this.support = new OrderHandlerSupport(jsonMapper);
    }

    @Override
    public String taskType() {
        return "payment.validate";
    }

    @Override
    public TaskResult execute(TaskContext context) {
        JsonNode input = support.parseInput(context);
        support.applySimulatedDelayAndFaults(context, input);

        ObjectNode output = support.createObject();
        output.put("paymentAuthorized", true);
        output.put("orderId", input.path("orderId").asString("unknown-order"));
        output.put("idempotencyToken", context.idempotencyKey());
        output.put("attemptNumber", context.attemptNumber());
        return TaskResult.success(support.toJson(output));
    }
}
