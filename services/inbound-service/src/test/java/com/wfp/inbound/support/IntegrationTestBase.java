package com.wfp.inbound.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class of all integration tests: the full application against real PostgreSQL and Kafka
 * (ADR-0013). The containers are started once per test JVM and shared by all test classes, so the
 * Spring context is cached too. Flyway runs as {@code inbound_owner}, the application as {@code inbound_app}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestSecurityConfig.class)
// no backfill from services that happen to run on this machine; ReadModelBackfillIntegrationTest uses its own stub
@TestPropertySource(properties = {"inbound.backfill.catalog-url=http://localhost:1",
        "inbound.backfill.warehouse-url=http://localhost:1", "inbound.backfill.token-uri=http://localhost:1",
        "inbound.backfill.retry-delay=1d"})
public abstract class IntegrationTestBase {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18")
            .withDatabaseName("inbound_db")
            .withInitScript("test-db-init.sql");
    // The start sometimes fails with "testcontainers_start.sh: Text file busy" (exit code 126).
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0")
            // the message limit of infra/docker-compose.yml
            .withEnv("KAFKA_MESSAGE_MAX_BYTES", "10485760")
            .withStartupAttempts(3);

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "inbound_app");
        registry.add("spring.datasource.password", () -> "app");
        registry.add("spring.flyway.user", () -> "inbound_owner");
        registry.add("spring.flyway.password", () -> "owner");
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("inbound.outbox.relay-delay", () -> "100ms");
    }

    /** Runs DDL as the owner role (the application role has DML only), for example a failure-injecting trigger. */
    protected static void executeAsOwner(String sql) {
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), "inbound_owner", "owner");
             var statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    protected static String kafkaBootstrapServers() {
        return KAFKA.getBootstrapServers();
    }
}
