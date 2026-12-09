package com.sutra.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = SutraApiApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "sutra.bootstrap.seed-order-workflow=false"
)
@Import(PostgresTestConfig.class)
class ApiBootstrapFlywayIT {

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private Environment environment;

    @LocalServerPort
    private int port;

    @Test
    void appliesFlywayMigrationsValidatesSchemaAndServesHealthEndpoint() {
        List<String> tables = jdbcClient.sql("""
                        SELECT table_name
                        FROM information_schema.tables
                        WHERE table_schema = 'public'
                        """)
                .query(String.class)
                .list();

        assertThat(tables).contains(
                "workflows",
                "workflow_steps",
                "workflow_edges",
                "workers",
                "workflow_runs",
                "tasks",
                "task_dependencies",
                "task_attempts",
                "execution_events",
                "flyway_schema_history"
        );

        List<String> indexes = jdbcClient.sql("""
                        SELECT indexname
                        FROM pg_indexes
                        WHERE schemaname = 'public'
                        """)
                .query(String.class)
                .list();

        assertThat(indexes).contains(
                "idx_tasks_claimable",
                "idx_tasks_lease_expiry",
                "idx_task_deps_child",
                "idx_execution_events_outbox",
                "uq_workflow_runs_idempotency"
        );

        Map<String, String> taskReloptions = new LinkedHashMap<>();
        jdbcClient.sql("""
                        SELECT opt.option_name, opt.option_value
                        FROM pg_class c
                        JOIN pg_namespace n ON n.oid = c.relnamespace
                        CROSS JOIN LATERAL pg_options_to_table(c.reloptions) AS opt
                        WHERE n.nspname = 'public'
                          AND c.relname = 'tasks'
                        """)
                .query((rs, rowNum) -> {
                    taskReloptions.put(rs.getString("option_name"), rs.getString("option_value"));
                    return null;
                })
                .list();

        assertThat(taskReloptions)
                .containsEntry("fillfactor", "70")
                .containsEntry("autovacuum_vacuum_scale_factor", "0.02")
                .containsEntry("autovacuum_vacuum_threshold", "500")
                .containsEntry("autovacuum_analyze_scale_factor", "0.01");

        assertThat(environment.getProperty("spring.jpa.open-in-view", Boolean.class)).isFalse();

        String healthBody = RestClient.create("http://localhost:" + port)
                .get()
                .uri("/actuator/health")
                .retrieve()
                .body(String.class);

        assertThat(healthBody).contains("\"status\":\"UP\"");
    }
}
