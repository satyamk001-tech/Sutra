package com.sutra.api.workflow;

import com.sutra.contracts.model.RetryPolicy;
import com.sutra.core.workflow.RegisterWorkflowCommand;
import com.sutra.core.workflow.WorkflowCatalogService;
import com.sutra.core.workflow.WorkflowEdgeDefinition;
import com.sutra.core.workflow.WorkflowStepDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Objects;

/**
 * Seeds the canonical {@code order-workflow} diamond DAG on startup when no workflow definitions exist yet.
 */
@Component
@ConditionalOnBean(WorkflowCatalogService.class)
@ConditionalOnProperty(prefix = "sutra.bootstrap", name = "seed-order-workflow", havingValue = "true")
public class OrderWorkflowBootstrap {

    private static final Logger log = LoggerFactory.getLogger(OrderWorkflowBootstrap.class);

    private final WorkflowCatalogService workflowCatalogService;
    private final JsonMapper jsonMapper;

    public OrderWorkflowBootstrap(WorkflowCatalogService workflowCatalogService, JsonMapper jsonMapper) {
        this.workflowCatalogService = Objects.requireNonNull(
                workflowCatalogService, "workflowCatalogService must not be null");
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper must not be null");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seedIfEmpty() {
        if (!workflowCatalogService.listWorkflows(1).isEmpty()) {
            return;
        }
        RetryPolicy defaults = RetryPolicy.defaults();
        ObjectNode defaultConfig = jsonMapper.createObjectNode().put("seeded", true);

        RegisterWorkflowCommand command = new RegisterWorkflowCommand(
                "order-workflow",
                null,
                "Order payment, parallel inventory & fraud screening, shipment, and confirmation",
                List.of(
                        new WorkflowStepDefinition("validate-payment", "Validate Payment", "payment.validate", defaultConfig, defaults),
                        new WorkflowStepDefinition("reserve-inventory", "Reserve Inventory", "inventory.reserve", defaultConfig, defaults),
                        new WorkflowStepDefinition("fraud-check", "Fraud Screening", "fraud.check", defaultConfig, defaults),
                        new WorkflowStepDefinition("arrange-shipment", "Arrange Shipment", "shipping.arrange", defaultConfig, defaults),
                        new WorkflowStepDefinition("send-confirmation", "Send Confirmation", "notification.send", defaultConfig, defaults)
                ),
                List.of(
                        new WorkflowEdgeDefinition("validate-payment", "reserve-inventory"),
                        new WorkflowEdgeDefinition("validate-payment", "fraud-check"),
                        new WorkflowEdgeDefinition("reserve-inventory", "arrange-shipment"),
                        new WorkflowEdgeDefinition("fraud-check", "arrange-shipment"),
                        new WorkflowEdgeDefinition("arrange-shipment", "send-confirmation")
                )
        );

        var created = workflowCatalogService.registerWorkflow(command);
        log.info("Bootstrapped default workflow '{}' version {} (id={})",
                created.name(), created.version(), created.id());
    }
}
