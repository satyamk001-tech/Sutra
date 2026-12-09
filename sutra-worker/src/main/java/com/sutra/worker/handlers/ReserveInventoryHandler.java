package com.sutra.worker.handlers;

import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskHandler;
import com.sutra.contracts.spi.TaskResult;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reserves order inventory idempotently after payment validation succeeds.
 */
@Component
public class ReserveInventoryHandler implements TaskHandler {

    private final OrderHandlerSupport support;

    public ReserveInventoryHandler(JsonMapper jsonMapper) {
        this.support = new OrderHandlerSupport(jsonMapper);
    }

    @Override
    public String taskType() {
        return "inventory.reserve";
    }

    @Override
    public TaskResult execute(TaskContext context) {
        JsonNode input = support.parseInput(context);
        support.applySimulatedDelayAndFaults(context, input);

        ObjectNode output = support.createObject();
        output.put("inventoryReserved", true);
        output.put("reservationKey", context.idempotencyKey());
        output.put("orderId", input.path("orderId").asString("unknown-order"));
        return TaskResult.success(support.toJson(output));
    }
}
