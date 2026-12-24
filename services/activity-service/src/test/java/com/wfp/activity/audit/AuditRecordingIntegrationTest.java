package com.wfp.activity.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.activity.common.retention.RetentionJob;
import com.wfp.activity.support.DeliveryCounter;
import com.wfp.activity.support.IntegrationTestBase;
import com.wfp.activity.support.KafkaTestSupport;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;

/** UC-ACTIVITY-001 end to end: {@code audit.events} to {@code audit_entry}, and the dead-letter topic. */
@ExtendWith(OutputCaptureExtension.class)
class AuditRecordingIntegrationTest extends IntegrationTestBase {

    private static final String TOPIC = "audit.events";

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JdbcClient jdbc;
    @Autowired AuditEntryRepository entries;
    @Autowired RetentionJob retention;
    @Autowired DeliveryCounter deliveries;

    /** A payload with all fields; {@code resourceId} identifies the test's event. */
    private static String payload(String resourceId) {
        return """
                {"actorId":"8f1c2d3e-0000-7000-8000-000000000001","actorRoles":["WAREHOUSE_MANAGER","FUTURE_ROLE"],
                 "sellerId":"0198c3a0-0000-7000-8000-0000000000a1","warehouseId":"0198c3a0-0000-7000-8000-0000000000b1",
                 "action":"STOCK_ADJUSTED","resourceType":"PRODUCT","resourceId":"%s",
                 "occurredAt":"2026-12-24T09:30:00.123Z","traceId":"4bf92f3577b34da6a3ce929d0e0e4736",
                 "details":{"quantityDelta":-2,"note":null},"futureField":1}
                """.formatted(resourceId);
    }

    private static String event(UUID id, String data) {
        return """
                {"specversion":"1.0","id":"%s","source":"/inventory-service","type":"audit.AuditRecorded.v1",
                 "time":"2026-12-24T09:30:00.123Z","datacontenttype":"application/json","data":%s}
                """.formatted(id, data);
    }

    private long count(String table, UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE event_id = ?").param(eventId)
                .query(Long.class).single();
    }

    private void send(String message) {
        kafka.send(TOPIC, "resource", message);
    }

    private AuditEntry awaitEntry(UUID eventId) {
        await().atMost(Duration.ofSeconds(30)).until(() -> count("audit_entry", eventId) == 1);
        return entries.findByEventId(eventId).orElseThrow();
    }

    private void awaitDeadLetters(List<String> messages) {
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            var values = new ArrayList<String>();
            await().atMost(Duration.ofSeconds(60)).until(() -> {
                KafkaTestSupport.poll(dlt, 1, Duration.ofSeconds(2)).stream()
                        .map(ConsumerRecord::value).forEach(values::add);
                return values.containsAll(messages);
            });
        }
    }

    /** AC: one AuditRecorded event produces exactly one entry with all payload fields and event_source. */
    @Test
    void uc001_ac1_eventIsStoredWithAllFields() {
        UUID id = UUID.randomUUID();
        Instant before = Instant.now().minusSeconds(1);

        send(event(id, payload("product-1")));
        AuditEntry entry = awaitEntry(id);

        assertThat(entry.getId().version()).isEqualTo(7);
        assertThat(entry.getEventId()).isEqualTo(id);
        assertThat(entry.getEventType()).isEqualTo("audit.AuditRecorded.v1");
        assertThat(entry.getEventSource()).isEqualTo("/inventory-service");
        assertThat(entry.getActorId()).isEqualTo("8f1c2d3e-0000-7000-8000-000000000001");
        assertThat(entry.getActorRoles()).containsExactly("WAREHOUSE_MANAGER", "FUTURE_ROLE");
        assertThat(entry.getSellerId()).hasToString("0198c3a0-0000-7000-8000-0000000000a1");
        assertThat(entry.getWarehouseId()).hasToString("0198c3a0-0000-7000-8000-0000000000b1");
        assertThat(entry.getAction()).isEqualTo("STOCK_ADJUSTED");
        assertThat(entry.getResourceType()).isEqualTo("PRODUCT");
        assertThat(entry.getResourceId()).isEqualTo("product-1");
        assertThat(entry.getOccurredAt()).isEqualTo(Instant.parse("2026-12-24T09:30:00.123Z"));
        assertThat(entry.getTraceId()).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(jdbc.sql("SELECT details = CAST(? AS jsonb) FROM audit_entry WHERE event_id = ?")
                .params("{\"quantityDelta\":-2,\"note\":null}", id).query(Boolean.class).single()).isTrue();
        assertThat(entry.getDetails()).contains("quantityDelta");
        assertThat(entry.getRecordedAt()).isBetween(before, Instant.now().plusSeconds(1));
        assertThat(count("processed_event", id)).isEqualTo(1);
    }

    /** AC: the same event delivered twice, also after its inbox row was purged, produces one entry. */
    @Test
    void uc001_ac2_duplicateIsStoredOnce_alsoAfterTheInboxPurge() {
        UUID id = UUID.randomUUID();
        String message = event(id, payload("product-2"));
        send(message);
        send(message);
        UUID marker = UUID.randomUUID();
        send(event(marker, payload("marker-2")));
        awaitEntry(marker); // same key, so both copies have been handled
        assertThat(count("audit_entry", id)).isEqualTo(1);

        jdbc.sql("UPDATE processed_event SET processed_at = now() - interval '31 days' WHERE event_id = ?")
                .param(id).update();
        retention.purge();
        assertThat(count("processed_event", id)).isZero();
        send(message);

        await().atMost(Duration.ofSeconds(30)).until(() -> count("processed_event", id) == 1);
        assertThat(count("audit_entry", id)).isEqualTo(1);
    }

    /** AC: a system actor with roles ["SYSTEM"] is stored unchanged; AC: an empty list is stored empty. */
    @Test
    void uc001_ac3_ac4_systemActorAndEmptyRoles() {
        UUID system = UUID.randomUUID();
        UUID applicant = UUID.randomUUID();

        send(event(system, payload("s").replaceAll("\"actorId\":\"[^\"]*\"", "\"actorId\":\"system:inventory-service\"")
                .replaceAll("\"actorRoles\":\\[[^\\]]*\\]", "\"actorRoles\":[\"SYSTEM\"]")));
        send(event(applicant, payload("a").replaceAll("\"actorRoles\":\\[[^\\]]*\\]", "\"actorRoles\":[]")));

        AuditEntry entry = awaitEntry(system);
        assertThat(entry.getActorId()).isEqualTo("system:inventory-service");
        assertThat(entry.getActorRoles()).containsExactly("SYSTEM");
        assertThat(awaitEntry(applicant).getActorRoles()).isEmpty();
        assertThat(jdbc.sql("SELECT actor_roles::text FROM audit_entry WHERE event_id = ?").param(applicant)
                .query(String.class).single()).isEqualTo("{}");
    }

    /** An unknown type on this topic leaves a warning and an inbox row, and does not block later events. */
    @Test
    void unexpectedEventTypeIsReported(CapturedOutput output) {
        UUID unexpected = UUID.randomUUID();
        UUID next = UUID.randomUUID();

        send(event(unexpected, payload("v2")).replace("AuditRecorded.v1", "AuditRecorded.v2"));
        send(event(next, payload("after")));
        awaitEntry(next);

        assertThat(count("audit_entry", unexpected)).isZero();
        assertThat(count("processed_event", unexpected)).isEqualTo(1);
        assertThat(output).contains("Audit event " + unexpected + " of unexpected type audit.AuditRecorded.v2");
    }

    /** AC: details larger than 16 KB are stored as {"truncated": true}. */
    @Test
    void uc001_ac5_largeDetailsAreTruncated() {
        UUID id = UUID.randomUUID();

        send(event(id, payload("big").replace("\"note\":null", "\"note\":\"" + "x".repeat(17_000) + "\"")));
        awaitEntry(id);

        assertThat(jdbc.sql("SELECT details::text FROM audit_entry WHERE event_id = ?").param(id)
                .query(String.class).single()).isEqualTo("{\"truncated\": true}");
    }

    /**
     * AC: missing or null actorRoles and a missing action end in the dead-letter topic on the first attempt, logged
     * at ERROR (TL-9). The other rows cover E1 and unparseable payloads.
     */
    @Test
    void uc001_ac4_ac7_invalidEventsAreDeadLetteredOnTheFirstAttempt() {
        List<UUID> ids = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        String valid = payload("invalid");
        for (String data : List.of(
                valid.replaceAll("\"actorRoles\":\\[[^\\]]*\\],", ""),
                valid.replaceAll("\"actorRoles\":\\[[^\\]]*\\]", "\"actorRoles\":null"),
                valid.replace("\"action\":\"STOCK_ADJUSTED\",", ""),
                valid.replace("STOCK_ADJUSTED", "stockAdjusted"),
                valid.replaceAll("\"actorRoles\":\\[[^\\]]*\\]", "\"actorRoles\":\"ADMIN\""),
                valid.replaceAll("\"actorRoles\":\\[[^\\]]*\\]", "\"actorRoles\":[1]"),
                valid.replace("\"sellerId\":\"0198c3a0-0000-7000-8000-0000000000a1\"", "\"sellerId\":\"nope\""),
                valid.replace("\"2026-12-24T09:30:00.123Z\"", "1766568600"),
                valid.replace("\"quantityDelta\":-2", "\"quantityDelta\":\"\\u0000\""),
                "\"not an object\"", "null")) {
            UUID id = UUID.randomUUID();
            ids.add(id);
            messages.add(event(id, data));
        }
        messages.add("{ not json " + UUID.randomUUID());
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        var root = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        root.addAppender(appender);
        try {
            messages.forEach(this::send);
            awaitDeadLetters(messages);
        } finally {
            root.detachAppender(appender);
        }

        assertThat(messages).allSatisfy(message -> assertThat(deliveries.of(message)).as(message).isEqualTo(1));
        assertThat(ids).allSatisfy(id -> {
            assertThat(count("audit_entry", id)).isZero();
            assertThat(count("processed_event", id)).isZero();
        });
        assertThat(List.copyOf(appender.list)).filteredOn(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR
                && e.getFormattedMessage().startsWith("Dead-lettering record audit.events-"))
                .hasSize(messages.size());
    }

    /** E2: a database error is transient; three attempts, then the dead-letter topic and no inbox row. */
    @Test
    void uc001_e2_databaseFailureIsRetriedThreeTimesThenDeadLettered() {
        UUID id = UUID.randomUUID();
        String message = event(id, payload("db-down"));
        executeAsOwner("""
                CREATE FUNCTION test_fail_insert() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN RAISE EXCEPTION 'unavailable' USING ERRCODE = '57P03'; END $$;
                CREATE TRIGGER test_fail_insert BEFORE INSERT ON audit_entry FOR EACH ROW
                    WHEN (NEW.resource_id = 'db-down') EXECUTE FUNCTION test_fail_insert();
                """);
        try {
            send(message);
            awaitDeadLetters(List.of(message));
        } finally {
            executeAsOwner("DROP TRIGGER test_fail_insert ON audit_entry; DROP FUNCTION test_fail_insert()");
        }

        assertThat(deliveries.of(message)).isEqualTo(3);
        assertThat(count("audit_entry", id)).isZero();
        assertThat(count("processed_event", id)).isZero();
    }
}
