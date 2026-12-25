package com.wfp.attachment.support;

import java.time.Duration;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Base class of all integration tests: the full application against real PostgreSQL, Kafka and
 * MinIO (ADR-0013, ADR-0011). The containers are started once per test JVM and shared by all test classes, so the
 * Spring context is cached too. Flyway runs as {@code attachment_owner}, the application as {@code attachment_app}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestSecurityConfig.class)
public abstract class IntegrationTestBase {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18")
            .withDatabaseName("attachment_db")
            .withInitScript("test-db-init.sql");
    // The start sometimes fails with "testcontainers_start.sh: Text file busy" (exit code 126).
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0")
            .withStartupAttempts(3);
    // The image of ADR-0011 and infra/docker-compose.yml; the log line comes after the bucket setup and its restart.
    static final GenericContainer<?> MINIO = new GenericContainer<>(DockerImageName.parse(
            "bitnamilegacy/minio:2025.7.23-debian-12-r5"
                    + "@sha256:f24044f19432b7664fb956eade7dbb55ed5f7f22f08eb7c8fce68ac0ffaceca4"))
            .withEnv("MINIO_ROOT_USER", "test-access-key")
            .withEnv("MINIO_ROOT_PASSWORD", "test-secret-key")
            .withEnv("MINIO_DEFAULT_BUCKETS", "warehouse-attachments")
            .withExposedPorts(9000)
            .waitingFor(new WaitAllStrategy()
                    .withStrategy(Wait.forLogMessage(".*MinIO setup finished.*", 1))
                    .withStrategy(Wait.forHttp("/minio/health/ready").forPort(9000))
                    .withStartupTimeout(Duration.ofMinutes(2)));

    static {
        POSTGRES.start();
        KAFKA.start();
        MINIO.start();
        createTopics("audit.events", "audit.events.dlt",
                "inbound.inbound-shipment.events", "inbound.inbound-shipment.events.dlt",
                "fulfillment.fulfillment-order.events", "fulfillment.fulfillment-order.events.dlt",
                "inventory.quarantine-lot.events", "inventory.quarantine-lot.events.dlt",
                TestEventListener.TOPIC, TestEventListener.TOPIC + ".dlt",
                TestEventListener.TRANSIENT_TOPIC, TestEventListener.TRANSIENT_TOPIC + ".dlt",
                TestEventListener.MAPPED_TOPIC, TestEventListener.MAPPED_TOPIC + ".dlt",
                TestEventListener.MULTI_TOPIC, TestEventListener.MULTI_TOPIC + ".dlt",
                TestEventListener.IO_TOPIC, TestEventListener.IO_TOPIC + ".dlt",
                TestEventListener.UNWRAPPED_TOPIC, TestEventListener.UNWRAPPED_TOPIC + ".dlt");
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
        registry.add("spring.datasource.username", () -> "attachment_app");
        registry.add("spring.datasource.password", () -> "app");
        registry.add("spring.flyway.user", () -> "attachment_owner");
        registry.add("spring.flyway.password", () -> "owner");
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("attachment.outbox.relay-delay", () -> "100ms");
        // the tests run the clean-up themselves
        registry.add("attachment.cleanup.cron", () -> "-");
        registry.add("attachment.storage.endpoint",
                () -> "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000));
        registry.add("attachment.storage.access-key", () -> "test-access-key");
        registry.add("attachment.storage.secret-key", () -> "test-secret-key");
    }

    /** Runs DDL as the owner role (the application role has DML only), for example a failure-injecting trigger. */
    protected static void executeAsOwner(String sql) {
        try (var connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), "attachment_owner", "owner");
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
