package com.sutra.worker;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.util.ClassUtils;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = SutraWorkerApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "sutra.worker.enabled=false"
)
@Import(WorkerBootstrapNoFlywayIT.IsolatedPostgresConfig.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WorkerBootstrapNoFlywayIT {

    @TestConfiguration(proxyBeanMethods = false)
    static class IsolatedPostgresConfig {
        @Bean(destroyMethod = "stop")
        @ServiceConnection
        PostgreSQLContainer isolatedPostgresContainer() {
            PostgreSQLContainer container = new PostgreSQLContainer("postgres:18-alpine")
                    .withDatabaseName("sutra_empty_test")
                    .withUsername("sutra")
                    .withPassword("sutra");
            container.start();
            return container;
        }
    }

    @Autowired
    private ObjectProvider<Flyway> flywayProvider;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private Environment environment;

    @Test
    void bootsInNonWebModeWithoutFlywayOrDdlMutations() {
        assertThat(flywayProvider.getIfAvailable()).isNull();
        assertThat(environment.getProperty("spring.flyway.enabled", Boolean.class)).isFalse();

        assertThat(ClassUtils.isPresent(
                "org.springframework.web.context.WebApplicationContext",
                getClass().getClassLoader()
        )).isFalse();
        assertThat(new SpringApplication(SutraWorkerApplication.class).getWebApplicationType())
                .isEqualTo(WebApplicationType.NONE);
        assertThat(environment.getProperty("spring.main.web-application-type", WebApplicationType.class))
                .isEqualTo(WebApplicationType.NONE);

        Long publicTableCount = jdbcClient.sql("""
                        SELECT count(*)
                        FROM information_schema.tables
                        WHERE table_schema = 'public'
                        """)
                .query(Long.class)
                .single();
        assertThat(publicTableCount).isZero();

        String statementTimeout = jdbcClient.sql("SHOW statement_timeout")
                .query(String.class)
                .single();
        assertThat(statementTimeout).isEqualTo("15s");

        assertThat(environment.getProperty("spring.jpa.open-in-view", Boolean.class)).isFalse();
    }
}
