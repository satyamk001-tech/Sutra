package com.sutra.core;

import com.sutra.contracts.model.AggregateType;
import com.sutra.contracts.model.BackoffStrategy;
import com.sutra.core.taskengine.internal.JdbcPersistenceProbeDao;
import com.sutra.core.workflow.internal.WorkflowEdgeEntity;
import com.sutra.core.workflow.internal.WorkflowEntity;
import com.sutra.core.workflow.internal.WorkflowJpaRepository;
import com.sutra.core.workflow.internal.WorkflowStepEntity;
import com.zaxxer.hikari.HikariDataSource;
import org.hibernate.LazyInitializationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(classes = SutraCoreTestApplication.class)
@Import(PostgresTestConfig.class)
class PersistenceFoundationIT {

    @Autowired
    private WorkflowJpaRepository workflowJpaRepository;

    @Autowired
    private JdbcPersistenceProbeDao jdbcPersistenceProbeDao;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private HikariDataSource hikariDataSource;

    @Autowired
    private JsonMapper jsonMapper;

    @AfterEach
    void cleanupTables() {
        transactionTemplate.executeWithoutResult(status -> {
            jdbcClient.sql("DELETE FROM execution_events").update();
            jdbcClient.sql("DELETE FROM workflow_edges").update();
            jdbcClient.sql("DELETE FROM workflow_steps").update();
            jdbcClient.sql("DELETE FROM workflows").update();
        });
    }

    @Test
    void jpaRoundTripsWorkflowAggregateWithJackson3JsonbAndEnforcesOsivOff() {
        ObjectNode stepConfig = jsonMapper.createObjectNode();
        stepConfig.put("endpoint", "https://payments.internal/charge");
        stepConfig.put("timeoutMs", 2500);
        ObjectNode nestedHeaders = stepConfig.putObject("headers");
        nestedHeaders.put("x-idempotent", true);

        WorkflowEntity workflow = new WorkflowEntity("order-processing", 1, "Order payment and fulfillment");
        WorkflowStepEntity validatePayment = new WorkflowStepEntity(
                "validate-payment",
                "Validate Payment",
                "payment.validate",
                stepConfig,
                3,
                BackoffStrategy.FIXED,
                5,
                1.0,
                120
        );
        WorkflowStepEntity reserveInventory = new WorkflowStepEntity(
                "reserve-inventory",
                "Reserve Inventory",
                "inventory.reserve",
                null,
                5,
                BackoffStrategy.EXPONENTIAL,
                10,
                2.0,
                300
        );

        workflow.addStep(validatePayment);
        workflow.addStep(reserveInventory);
        workflow.addEdge(new WorkflowEdgeEntity(validatePayment, reserveInventory));

        WorkflowEntity saved = workflowJpaRepository.saveAndFlush(workflow);
        UUID workflowId = saved.getId();
        assertThat(workflowId).isNotNull();

        WorkflowEntity loadedGraph = workflowJpaRepository.findWithGraphById(workflowId).orElseThrow();
        assertThat(loadedGraph.getName()).isEqualTo("order-processing");
        assertThat(loadedGraph.getSteps()).hasSize(2);
        assertThat(loadedGraph.getEdges()).hasSize(1);

        WorkflowStepEntity reloadedFirst = loadedGraph.getSteps().stream()
                .filter(step -> "validate-payment".equals(step.getStepKey()))
                .findFirst()
                .orElseThrow();
        assertThat(reloadedFirst.getBackoffStrategy()).isEqualTo(BackoffStrategy.FIXED);
        assertThat(reloadedFirst.getDefaultConfig().path("endpoint").asString())
                .isEqualTo("https://payments.internal/charge");
        assertThat(reloadedFirst.getDefaultConfig().path("timeoutMs").asInt()).isEqualTo(2500);
        assertThat(reloadedFirst.getDefaultConfig().path("headers").path("x-idempotent").asBoolean()).isTrue();

        WorkflowStepEntity reloadedSecond = loadedGraph.getSteps().stream()
                .filter(step -> "reserve-inventory".equals(step.getStepKey()))
                .findFirst()
                .orElseThrow();
        assertThat(reloadedSecond.getBackoffStrategy()).isEqualTo(BackoffStrategy.EXPONENTIAL);
        assertThat(reloadedSecond.getDefaultConfig().isObject()).isTrue();
        assertThat(reloadedSecond.getDefaultConfig()).isEmpty();

        WorkflowEntity detached = workflowJpaRepository.findById(workflowId).orElseThrow();
        assertThatThrownBy(() -> detached.getSteps().size())
                .isInstanceOf(LazyInitializationException.class);
    }

    @Test
    void jdbcClientRoundTripsJsonbPgObjectInsideTransactionTemplate() {
        UUID eventId = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();
        Map<String, Object> payload = Map.of(
                "orderId", "ord-42",
                "amount", 1995,
                "meta", Map.of("currency", "USD", "attempt", 1)
        );

        long insertedId = jdbcPersistenceProbeDao.insertAuditEventProbe(
                eventId,
                AggregateType.WORKFLOW,
                aggregateId,
                null,
                "WORKFLOW_PROBE_RECORDED",
                payload
        );
        assertThat(insertedId).isPositive();

        Optional<JsonNode> reloaded = jdbcPersistenceProbeDao.findEventPayload(eventId);
        assertThat(reloaded).isPresent();
        assertThat(reloaded.get().path("orderId").asString()).isEqualTo("ord-42");
        assertThat(reloaded.get().path("amount").asInt()).isEqualTo(1995);
        assertThat(reloaded.get().path("meta").path("currency").asString()).isEqualTo("USD");
        assertThat(reloaded.get().path("meta").path("attempt").asInt()).isEqualTo(1);
    }

    @Test
    void transactionTemplateRollsBackAtomicallyOnRuntimeException() {
        UUID eventId = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
            jdbcPersistenceProbeDao.insertAuditEventProbe(
                    eventId,
                    AggregateType.WORKFLOW,
                    aggregateId,
                    null,
                    "WORKFLOW_ROLLBACK_PROBE",
                    Map.of("rollback", true)
            );
            throw new IllegalStateException("Simulated failure forcing rollback");
        }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Simulated failure");

        assertThat(jdbcPersistenceProbeDao.findEventPayload(eventId)).isEmpty();
    }

    @Test
    void hikariPoolAndPostgresSessionTimeoutsAreEnforced() {
        assertThat(hikariDataSource.getConnectionTimeout()).isEqualTo(3000L);

        Map<String, String> timeouts = jdbcPersistenceProbeDao.readSessionTimeouts();
        assertThat(timeouts)
                .containsEntry("statement_timeout", "15s")
                .containsEntry("lock_timeout", "5s")
                .containsEntry("idle_in_transaction_session_timeout", "30s");
    }
}
