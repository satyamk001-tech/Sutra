package com.sutra.worker.handlers;

import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskHandler;
import com.sutra.contracts.spi.TaskResult;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Sends final order confirmation once shipment arrangement succeeds.
 */
@Component
public class SendConfirmationHandler implements TaskHandler {

    private final OrderHandlerSupport support;

    public SendConfirmationHandler(JsonMapper jsonMapper) {
        this.support = new OrderHandlerSupport(jsonMapper);
    }

    @Override
    public String taskType() {
        return "notification.send";
    }

    @Override
    public TaskResult execute(TaskContext context) {
        JsonNode input = support.parseInput(context);
        support.applySimulatedDelayAndFaults(context, input);

        String trackingReference = input.path("upstreamOutputs")
                .path("arrange-shipment")
                .path("trackingReference")
                .asString("UNSET");

        ObjectNode output = support.createObject();
        output.put("confirmationSent", true);
        output.put("trackingReference", trackingReference);
        output.put("idempotencyToken", context.idempotencyKey());
        return TaskResult.success(support.toJson(output));
    }
}
