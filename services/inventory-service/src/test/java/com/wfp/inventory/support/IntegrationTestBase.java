package com.wfp.inventory.support;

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
 * Spring context is cached too. Flyway runs as {@code inventory_owner}, the application as {@code inventory_app}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestSecurityConfig.class)
public abstract class IntegrationTestBase {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18")
            .withDatabaseName("inventory_db")
            .withInitScript("test-db-init.sql");
    // The start sometimes fails with "testcontainers_start.sh: Text file busy" (exit code 126).
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0")
            // the message limit of infra/docker-compose.yml
            .withEnv("KAFKA_MESSAGE_MAX_BYTES", "10485760")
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
                "warehouse.warehouse.events", "warehouse.warehouse.events.dlt",
                "warehouse.location.events", "warehouse.location.events.dlt",
                "inbound.inbound-shipment.events", "inbound.inbound-shipment.events.dlt",
                "fulfillment.fulfillment-order.events", "fulfillment.fulfillment-order.events.dlt",
                "inventory.quarantine-lot.events",
                "inventory.reservation.events", "inventory.stock.events");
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
        registry.add("spring.datasource.username", () -> "inventory_app");
        registry.add("spring.datasource.password", () -> "app");
        registry.add("spring.flyway.user", () -> "inventory_owner");
        registry.add("spring.flyway.password", () -> "owner");
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("inventory.outbox.relay-delay", () -> "100ms");
        // the backfill of the shared context must not reach a real stack on the default ports
        registry.add("inventory.backfill.catalog-url", () -> "http://localhost:1");
        registry.add("inventory.backfill.warehouse-url", () -> "http://localhost:1");
        registry.add("inventory.backfill.token-uri", () -> "http://localhost:1/token");
    }

    /** Runs DDL as the owner role (the application role has DML only), for example a failure-injecting trigger. */
    protected static void executeAsOwner(String sql) {
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), "inventory_owner", "owner");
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
