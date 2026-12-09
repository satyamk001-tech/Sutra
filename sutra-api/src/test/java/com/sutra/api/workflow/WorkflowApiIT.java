package com.sutra.api.workflow;

import com.sutra.api.PostgresTestConfig;
import com.sutra.api.SutraApiApplication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(
        classes = SutraApiApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "sutra.bootstrap.seed-order-workflow=false"
)
@Import(PostgresTestConfig.class)
class WorkflowApiIT {

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcClient jdbcClient;

    @AfterEach
    void cleanup() {
        jdbcClient.sql("DELETE FROM workflow_edges").update();
        jdbcClient.sql("DELETE FROM workflow_steps").update();
        jdbcClient.sql("DELETE FROM workflows").update();
    }

    @Test
    void createsReadsVersionsAndRejectsInvalidWorkflowDefinitionsEndToEnd() {
        RestClient client = RestClient.create("http://localhost:" + port);

        String validDiamond = """
                {
                  "name": "order-workflow",
                  "version": 1,
                  "description": "End-to-end order workflow",
                  "steps": [
                    {
                      "stepKey": "validate-payment",
                      "name": "Validate Payment",
                      "taskType": "payment.validate",
                      "defaultConfig": { "gateway": "stripe" }
                    },
                    {
                      "stepKey": "reserve-inventory",
                      "name": "Reserve Inventory",
                      "taskType": "inventory.reserve"
                    },
                    {
                      "stepKey": "fraud-check",
                      "name": "Fraud Check",
                      "taskType": "fraud.check"
                    },
                    {
                      "stepKey": "arrange-shipment",
                      "name": "Arrange Shipment",
                      "taskType": "shipping.arrange"
                    }
                  ],
                  "edges": [
                    { "fromStepKey": "validate-payment", "toStepKey": "reserve-inventory" },
                    { "fromStepKey": "validate-payment", "toStepKey": "fraud-check" },
                    { "fromStepKey": "reserve-inventory", "toStepKey": "arrange-shipment" },
                    { "fromStepKey": "fraud-check", "toStepKey": "arrange-shipment" }
                  ]
                }
                """;

        ResponseEntity<WorkflowResponse> created = client.post()
                .uri("/api/workflows")
                .contentType(MediaType.APPLICATION_JSON)
                .body(validDiamond)
                .retrieve()
                .toEntity(WorkflowResponse.class);

        assertThat(created.getStatusCode().value()).isEqualTo(201);
        assertThat(created.getBody()).isNotNull();
        assertThat(created.getBody().version()).isEqualTo(1);
        assertThat(created.getBody().steps()).hasSize(4);
        assertThat(created.getBody().edges()).hasSize(4);

        WorkflowResponse fetched = client.get()
                .uri("/api/workflows/{id}", created.getBody().id())
                .retrieve()
                .body(WorkflowResponse.class);
        assertThat(fetched).isNotNull();
        assertThat(fetched.id()).isEqualTo(created.getBody().id());
        assertThat(fetched.steps()).hasSize(4);

        assertThatThrownBy(() -> client.post()
                .uri("/api/workflows")
                .contentType(MediaType.APPLICATION_JSON)
                .body(validDiamond)
                .retrieve()
                .toBodilessEntity())
                .isInstanceOf(HttpClientErrorException.Conflict.class);

        String cyclicPayload = """
                {
                  "name": "bad-cycle",
                  "steps": [
                    { "stepKey": "a", "name": "A", "taskType": "t.a" },
                    { "stepKey": "b", "name": "B", "taskType": "t.b" }
                  ],
                  "edges": [
                    { "fromStepKey": "a", "toStepKey": "b" },
                    { "fromStepKey": "b", "toStepKey": "a" }
                  ]
                }
                """;

        assertThatThrownBy(() -> client.post()
                .uri("/api/workflows")
                .contentType(MediaType.APPLICATION_JSON)
                .body(cyclicPayload)
                .retrieve()
                .toBodilessEntity())
                .isInstanceOf(HttpClientErrorException.BadRequest.class);
    }
}
