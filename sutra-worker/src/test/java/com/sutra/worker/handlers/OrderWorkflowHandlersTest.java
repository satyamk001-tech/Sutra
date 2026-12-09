package com.sutra.worker.handlers;

import com.sutra.contracts.spi.TaskContext;
import com.sutra.contracts.spi.TaskExecutionException;
import com.sutra.contracts.spi.TaskResult;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderWorkflowHandlersTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void executesFullOrderWorkflowHandlerChainWithDeterministicIdempotencyKeys() {
        UUID runId = UUID.randomUUID();
        UUID payId = UUID.randomUUID();
        UUID invId = UUID.randomUUID();
        UUID fraudId = UUID.randomUUID();
        UUID shipId = UUID.randomUUID();
        UUID notifyId = UUID.randomUUID();

        ValidatePaymentHandler payment = new ValidatePaymentHandler(jsonMapper);
        ReserveInventoryHandler inventory = new ReserveInventoryHandler(jsonMapper);
        FraudCheckHandler fraud = new FraudCheckHandler(jsonMapper);
        ArrangeShipmentHandler shipment = new ArrangeShipmentHandler(jsonMapper);
        SendConfirmationHandler confirm = new SendConfirmationHandler(jsonMapper);

        TaskResult payRes = payment.execute(ctx(runId, payId, "validate-payment", "payment.validate",
                "{\"orderId\":\"ord-500\"}"));
        TaskResult invRes = inventory.execute(ctx(runId, invId, "reserve-inventory", "inventory.reserve",
                "{\"orderId\":\"ord-500\"}"));
        TaskResult fraudRes = fraud.execute(ctx(runId, fraudId, "fraud-check", "fraud.check",
                "{\"orderId\":\"ord-500\"}"));

        String joinInput = """
                {
                  "orderId": "ord-500",
                  "upstreamOutputs": {
                    "reserve-inventory": %s,
                    "fraud-check": %s
                  }
                }
                """.formatted(invRes.outputPayloadJson(), fraudRes.outputPayloadJson());

        TaskResult shipRes = shipment.execute(ctx(runId, shipId, "arrange-shipment", "shipping.arrange", joinInput));
        JsonNode shipJson = jsonMapper.readTree(shipRes.outputPayloadJson());
        assertThat(shipJson.path("shipmentScheduled").asBoolean()).isTrue();
        assertThat(shipJson.path("inventoryVerified").asBoolean()).isTrue();
        assertThat(shipJson.path("riskDecision").asString()).isEqualTo("APPROVED");

        String confirmInput = """
                {
                  "upstreamOutputs": {
                    "arrange-shipment": %s
                  }
                }
                """.formatted(shipRes.outputPayloadJson());
        TaskResult confirmRes = confirm.execute(
                ctx(runId, notifyId, "send-confirmation", "notification.send", confirmInput));
        assertThat(payRes.succeeded()).isTrue();
        assertThat(confirmRes.succeeded()).isTrue();
        assertThat(jsonMapper.readTree(confirmRes.outputPayloadJson()).path("trackingReference").asString())
                .startsWith("TRK-");
    }

    @Test
    void supportsSimulatedFailureInjectionByStepKey() {
        ValidatePaymentHandler payment = new ValidatePaymentHandler(jsonMapper);
        TaskContext context = ctx(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "validate-payment",
                "payment.validate",
                "{\"failOnStep\":\"validate-payment\",\"retryable\":false}"
        );

        assertThatThrownBy(() -> payment.execute(context))
                .isInstanceOf(TaskExecutionException.class)
                .satisfies(ex -> assertThat(((TaskExecutionException) ex).isRetryable()).isFalse());
    }

    private static TaskContext ctx(UUID runId, UUID taskId, String stepKey, String type, String input) {
        return new TaskContext(runId, taskId, stepKey, type, 1, 1L, runId + ":" + taskId, input);
    }
}
