package com.sutra.worker.handlers;

import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskHandler;
import com.sutra.contracts.spi.TaskResult;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Fan-in join handler creating a shipment label once inventory reservation and fraud screening complete.
 */
@Component
public class ArrangeShipmentHandler implements TaskHandler {

    private final OrderHandlerSupport support;

    public ArrangeShipmentHandler(JsonMapper jsonMapper) {
        this.support = new OrderHandlerSupport(jsonMapper);
    }

    @Override
    public String taskType() {
        return "shipping.arrange";
    }

    @Override
    public TaskResult execute(TaskContext context) {
        JsonNode input = support.parseInput(context);
        support.applySimulatedDelayAndFaults(context, input);

        JsonNode upstream = input.path("upstreamOutputs");
        boolean reserved = upstream.path("reserve-inventory").path("inventoryReserved").asBoolean(false);
        String riskDecision = upstream.path("fraud-check").path("riskDecision").asString("UNKNOWN");

        ObjectNode output = support.createObject();
        output.put("shipmentScheduled", true);
        output.put("inventoryVerified", reserved);
        output.put("riskDecision", riskDecision);
        output.put("trackingReference", "TRK-" + context.taskId().toString().substring(0, 8));
        output.put("idempotencyToken", context.idempotencyKey());
        return TaskResult.success(support.toJson(output));
    }
}
