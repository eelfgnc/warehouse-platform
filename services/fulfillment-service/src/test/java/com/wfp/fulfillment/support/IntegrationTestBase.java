package com.wfp.fulfillment.support;

import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class of all integration tests: the full application against real PostgreSQL and Kafka
 * (ADR-0013). The containers are started once per test JVM and shared by all test classes, so the
 * Spring context is cached too. Flyway runs as {@code fulfillment_owner}, the application as {@code fulfillment_app}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestSecurityConfig.class)
public abstract class IntegrationTestBase {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18")
            .withDatabaseName("fulfillment_db")
            .withInitScript("test-db-init.sql");
    // The start sometimes fails with "testcontainers_start.sh: Text file busy" (exit code 126).
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0")
            .withStartupAttempts(3);

    static {
        POSTGRES.start();
        KAFKA.start();
        createTopics("audit.events", "audit.events.dlt",
                TestEventListener.TOPIC, TestEventListener.TOPIC + ".dlt",
                TestEventListener.TRANSIENT_TOPIC, TestEventListener.TRANSIENT_TOPIC + ".dlt",
                TestEventListener.MAPPED_TOPIC, TestEventListener.MAPPED_TOPIC + ".dlt",
                TestEventListener.MULTI_TOPIC, TestEventListener.MULTI_TOPIC + ".dlt",
                TestEventListener.IO_TOPIC, TestEventListener.IO_TOPIC + ".dlt",
                TestEventListener.UNWRAPPED_TOPIC, TestEventListener.UNWRAPPED_TOPIC + ".dlt",
                "catalog.product.events", "catalog.product.events.dlt",
                "inventory.reservation.events", "inventory.reservation.events.dlt",
                "warehouse.task.events", "warehouse.task.events.dlt",
                "inventory.quarantine-lot.events", "inventory.quarantine-lot.events.dlt",
                "fulfillment.fulfillment-order.events");
    }

    /** Created up front: on a busy machine the automatic creation can take longer than the producer waits. */
    protected static void createTopics(String... names) {
        try (var admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(Stream.of(names).map(name -> new NewTopic(name, 1, (short) 1)).toList())
                    .all().get(60, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Kafka topics could not be created", e);
        }
    }

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "fulfillment_app");
        registry.add("spring.datasource.password", () -> "app");
        registry.add("spring.flyway.user", () -> "fulfillment_owner");
        registry.add("spring.flyway.password", () -> "owner");
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("fulfillment.outbox.relay-delay", () -> "100ms");
        // the backfill of the shared context must not reach a real stack on the default ports
        registry.add("fulfillment.backfill.catalog-url", () -> "http://localhost:1");
        registry.add("fulfillment.backfill.token-uri", () -> "http://localhost:1/token");
        registry.add("fulfillment.inventory.url", InventoryStub::url);
        registry.add("fulfillment.inventory.read-timeout", () -> "2s");
        registry.add("fulfillment.attachment.url", AttachmentStub::url);
        registry.add("fulfillment.attachment.read-timeout", () -> "2s");
    }

    /** Runs DDL as the owner role (the application role has DML only), for example a failure-injecting trigger. */
    protected static void executeAsOwner(String sql) {
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), "fulfillment_owner", "owner");
             var statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A connection of the application role, for tests that hold a row lock or an uncommitted change. */
    protected static java.sql.Connection openConnection() throws java.sql.SQLException {
        return java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), "fulfillment_app", "app");
    }

    protected static String kafkaBootstrapServers() {
        return KAFKA.getBootstrapServers();
    }
}
