package com.wfp.seller.support;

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
 * Spring context is cached too. Flyway runs as {@code seller_owner}, the application as {@code seller_app}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestSecurityConfig.class)
// the sync worker does not run by itself in tests; its own tests call it
@TestPropertySource(properties = "seller.provisioning.poll-delay=1d")
public abstract class IntegrationTestBase {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18")
            .withDatabaseName("seller_db")
            .withInitScript("test-db-init.sql");
    // The start sometimes fails with "testcontainers_start.sh: Text file busy" (exit code 126).
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0")
            .withStartupAttempts(3);

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "seller_app");
        registry.add("spring.datasource.password", () -> "app");
        registry.add("spring.flyway.user", () -> "seller_owner");
        registry.add("spring.flyway.password", () -> "owner");
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("seller.outbox.relay-delay", () -> "100ms");
    }

    /** Runs DDL as the owner role (the application role has DML only), for example a failure-injecting trigger. */
    protected static void executeAsOwner(String sql) {
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), "seller_owner", "owner");
             var statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** For tests that need a connection of their own, for example to hold a lock. */
    protected static String jdbcUrl() {
        return POSTGRES.getJdbcUrl();
    }

    protected static String kafkaBootstrapServers() {
        return KAFKA.getBootstrapServers();
    }
}
