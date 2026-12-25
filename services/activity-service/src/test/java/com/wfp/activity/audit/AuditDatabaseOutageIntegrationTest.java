package com.wfp.activity.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.activity.support.DeliveryCounter;
import com.wfp.activity.support.KafkaTestSupport;
import com.wfp.activity.support.OutageDatabase;
import com.wfp.activity.support.TcpProxy;
import com.wfp.activity.support.TestSecurityConfig;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * UC-ACTIVITY-001 E2: {@code audit.events} while the database is away. The database of this context is reached
 * through a proxy that is switched off and on again.
 */
@SpringBootTest(properties = {
        "activity.audit.database-retry.initial-interval=100ms",
        "activity.audit.database-retry.max-interval=300ms",
        "spring.datasource.hikari.connection-timeout=1000",
        "spring.datasource.hikari.validation-timeout=500",
        "spring.datasource.hikari.maximum-pool-size=4"})
@Import(TestSecurityConfig.class)
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class AuditDatabaseOutageIntegrationTest {

    private static final String TOPIC = "audit.events";
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private static TcpProxy database;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        database = OutageDatabase.register(registry);
    }

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JdbcClient jdbc;
    @Autowired DeliveryCounter deliveries;
    @Autowired MeterRegistry meters;
    @Autowired KafkaListenerEndpointRegistry listeners;

    /** The consumer must be at work before the database is taken away. */
    @BeforeEach
    void awaitConsumer() {
        database.up();
        UUID ready = UUID.randomUUID();
        send(event(ready, "ready"));
        awaitStored(ready);
    }

    @AfterEach
    void databaseBack() {
        database.up();
    }

    private static String event(UUID id, String resourceId) {
        return """
                {"specversion":"1.0","id":"%s","source":"/inventory-service","type":"audit.AuditRecorded.v1",
                 "data":{"actorId":"system:inventory-service","actorRoles":["SYSTEM"],"action":"STOCK_ADJUSTED",
                 "resourceType":"PRODUCT","resourceId":"%s","occurredAt":"2026-12-24T09:30:00.123Z"}}
                """.formatted(id, resourceId);
    }

    private void send(String message) {
        kafka.send(TOPIC, "resource", message);
    }

    private long stored(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM audit_entry WHERE event_id = ?").param(eventId)
                .query(Long.class).single();
    }

    private void awaitStored(UUID eventId) {
        await().atMost(TIMEOUT).ignoreExceptions().until(() -> stored(eventId) == 1);
    }

    private double outageGauge() {
        return meters.get(AuditOutageMonitor.GAUGE).gauge().value();
    }

    /**
     * What this context has dead-lettered, once that includes {@code expected}. The application contexts of other test
     * classes consume {@code audit.events} too, under their own group and with their database available.
     */
    private static List<String> deadLetters(String... expected) {
        var values = new ArrayList<String>();
        try (var dlt = KafkaTestSupport.consumer(OutageDatabase.kafkaBootstrapServers(), TOPIC + ".dlt")) {
            await().atMost(TIMEOUT).until(() -> {
                values.addAll(ownRecords(KafkaTestSupport.poll(dlt, 1, Duration.ofSeconds(2))));
                return values.containsAll(List.of(expected));
            });
            values.addAll(ownRecords(KafkaTestSupport.poll(dlt, Integer.MAX_VALUE, Duration.ofSeconds(1))));
        }
        return values;
    }

    private static List<String> ownRecords(List<ConsumerRecord<String, String>> records) {
        return records.stream()
                .filter(record -> {
                    var group = record.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP);
                    return group != null && OutageDatabase.CONSUMER_GROUP.equals(
                            new String(group.value(), StandardCharsets.UTF_8));
                })
                .map(ConsumerRecord::value)
                .toList();
    }

    private static int occurrences(CapturedOutput output, String text) {
        return output.getAll().split(java.util.regex.Pattern.quote(text), -1).length - 1;
    }

    /**
     * Events that arrive during the outage are retried far beyond the three attempts of TL-9 and stored once each
     * afterwards; an invalid one among them is dead-lettered and blocks nothing.
     */
    @Test
    void uc001_e2_entriesSurviveAnOutageAndInvalidEventsStillGoToTheDeadLetterTopic(CapturedOutput output) {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        String firstMessage = event(first, "during-outage-1");
        String invalid = event(UUID.randomUUID(), "invalid").replace("\"action\":\"STOCK_ADJUSTED\",", "");
        String secondMessage = event(second, "during-outage-2");

        database.down();
        send(firstMessage);
        send(invalid);
        send(secondMessage);
        send(firstMessage); // a duplicate that waits with the others
        await().atMost(TIMEOUT).until(() -> deliveries.of(firstMessage) >= 6);

        assertThat(outageGauge()).isEqualTo(1);
        assertThat(occurrences(output, "Database unavailable: audit.events is paused")).isEqualTo(1);

        database.up();
        awaitStored(second);
        await().atMost(TIMEOUT).until(() -> deliveries.of(firstMessage) > 6 && outageGauge() == 0);
        assertThat(deadLetters(invalid)).contains(invalid).doesNotContain(firstMessage, secondMessage);
        assertThat(deliveries.of(invalid)).isEqualTo(1);
        assertThat(output).contains("Database is back: audit.events continues");
        UUID last = UUID.randomUUID();
        send(event(last, "after-outage"));
        awaitStored(last); // the duplicate before it has been handled
        assertThat(stored(first)).isEqualTo(1);
        assertThat(stored(second)).isEqualTo(1);
    }

    /** The connection is cut while the insert runs. */
    @Test
    void uc001_e2_connectionLostDuringTheInsertIsRetried() {
        OutageDatabase.executeAsOwner("""
                CREATE FUNCTION test_slow_insert() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN PERFORM pg_sleep(3); RETURN NEW; END $$;
                CREATE TRIGGER test_slow_insert BEFORE INSERT ON audit_entry FOR EACH ROW
                    WHEN (NEW.resource_id = 'slow') EXECUTE FUNCTION test_slow_insert();
                """);
        UUID id = UUID.randomUUID();
        String message = event(id, "slow");
        try {
            send(message);
            await().atMost(TIMEOUT).until(() -> OutageDatabase.queryAsSuperuser(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event = 'PgSleep'") > 0);
            database.down();
            await().atMost(TIMEOUT).until(() -> deliveries.of(message) >= 4);
        } finally {
            OutageDatabase.executeAsOwner(
                    "DROP TRIGGER test_slow_insert ON audit_entry; DROP FUNCTION test_slow_insert()");
        }

        database.up();
        awaitStored(id);
    }

    /**
     * An entry that the database itself refuses is not an outage: it is dead-lettered after the bounded attempts,
     * also when it had been waiting for the database first.
     */
    @Test
    void uc001_e2_entryRefusedByTheDatabaseDoesNotBlockTheTopic() {
        OutageDatabase.executeAsOwner("""
                CREATE FUNCTION test_refuse_insert() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN RAISE EXCEPTION 'refused' USING ERRCODE = '23514'; END $$;
                CREATE TRIGGER test_refuse_insert BEFORE INSERT ON audit_entry FOR EACH ROW
                    WHEN (NEW.resource_id = 'refused') EXECUTE FUNCTION test_refuse_insert();
                """);
        UUID refused = UUID.randomUUID();
        UUID next = UUID.randomUUID();
        String message = event(refused, "refused");
        try {
            database.down();
            send(message);
            send(event(next, "next"));
            await().atMost(TIMEOUT).until(() -> deliveries.of(message) >= 4);
            int whileDown = deliveries.of(message);

            database.up();
            awaitStored(next);

            assertThat(deadLetters(message)).contains(message);
            // at most the attempt that was under way, then three with the database there
            assertThat(deliveries.of(message)).isBetween(whileDown + 1, whileDown + 4);
            assertThat(stored(refused)).isZero();
        } finally {
            database.up();
            OutageDatabase.executeAsOwner(
                    "DROP TRIGGER test_refuse_insert ON audit_entry; DROP FUNCTION test_refuse_insert()");
        }
    }

    /** Stopping the service during the outage neither hangs nor gives the record up. */
    @Test
    void uc001_e2_shutdownDuringTheRetriesKeepsTheRecord() {
        MessageListenerContainer container = listeners.getAllListenerContainers().stream()
                .filter(c -> List.of(c.getContainerProperties().getTopics()).contains(TOPIC))
                .findFirst().orElseThrow();
        UUID id = UUID.randomUUID();
        String message = event(id, "shutdown");

        database.down();
        send(message);
        await().atMost(TIMEOUT).until(() -> deliveries.of(message) >= 3);
        long started = System.nanoTime();
        container.stop();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(8));

        database.up();
        container.start();
        awaitStored(id);
    }
}
