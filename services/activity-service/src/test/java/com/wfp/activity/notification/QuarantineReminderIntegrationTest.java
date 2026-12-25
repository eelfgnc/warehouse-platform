package com.wfp.activity.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.activity.notification.NotificationEvents.Event;
import com.wfp.activity.support.IntegrationTestBase;
import com.wfp.activity.support.KafkaTestSupport;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * UC-ACTIVITY-006: the 14-day quarantine decision reminder, from the producer's topic to the notification. The job is
 * run by hand with a fixed clock; the scheduled one does not start during the tests.
 */
class QuarantineReminderIntegrationTest extends IntegrationTestBase {

    /** The {@code createdAt} of {@link NotificationEvents#lotCreated()}. */
    private static final Instant CREATED_AT = Instant.parse("2026-12-24T09:00:00Z");
    private static final Instant DUE_AT = CREATED_AT.plus(Duration.ofDays(14));
    private static final String TOPIC = QuarantineLotNotificationListener.TOPIC;

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JdbcClient jdbc;
    @Autowired ReminderRepository reminders;
    @Autowired NotificationRepository notifications;
    @Autowired NotificationTexts texts;
    @Autowired ReminderProperties properties;
    @Autowired PlatformTransactionManager transactionManager;

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM scheduled_reminder").update();
        jdbc.sql("DELETE FROM notification").update();
    }

    private record Reminder(String status, UUID sellerId, Instant dueAt, String payload, UUID createdBy,
                            UUID cancelledBy, UUID notificationId, Instant sentAt, Instant cancelledAt) {
    }

    private record Sent(UUID id, String audienceKey, String title, String body, String linkType, Instant occurredAt,
                        String dedupKey) {
    }

    private List<Reminder> reminder(UUID lot) {
        return jdbc.sql("SELECT * FROM scheduled_reminder WHERE subject_id = ?").param(lot)
                .query((rs, i) -> new Reminder(rs.getString("status"), rs.getObject("seller_id", UUID.class),
                        instant(rs.getObject("due_at", OffsetDateTime.class)), rs.getString("payload"),
                        rs.getObject("created_by_event_id", UUID.class),
                        rs.getObject("cancelled_by_event_id", UUID.class),
                        rs.getObject("notification_id", UUID.class),
                        instant(rs.getObject("sent_at", OffsetDateTime.class)),
                        instant(rs.getObject("cancelled_at", OffsetDateTime.class))))
                .list();
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private List<Sent> sent(UUID lot) {
        return jdbc.sql("SELECT * FROM notification WHERE type = 'QUARANTINE_DECISION_REMINDER' "
                        + "AND link_resource_id = ?").param(lot)
                .query((rs, i) -> new Sent(rs.getObject("id", UUID.class), rs.getString("audience_key"),
                        rs.getString("title"), rs.getString("body"), rs.getString("link_resource_type"),
                        instant(rs.getObject("occurred_at", OffsetDateTime.class)), rs.getString("dedup_key")))
                .list();
    }

    private static Event created(UUID lot) {
        return NotificationEvents.lotCreated()
                .with("\"lotId\":\"" + NotificationEvents.RESOURCE + "\"", "\"lotId\":\"" + lot + "\"");
    }

    private static Event decided(UUID lot, String decision) {
        return new Event(TOPIC, "inventory.QuarantineDispositionDecided.v1", """
                {"lotId":"%s","lotNumber":"QL-000007","sellerId":"%s","warehouseId":"%s","decision":"%s",\
                "decidedByUserId":"x","decidedAt":"2026-12-26T09:00:00.000Z"}""".formatted(lot,
                NotificationEvents.SELLER, NotificationEvents.WAREHOUSE_ID, decision));
    }

    private UUID send(Event event) {
        UUID id = UUID.randomUUID();
        send(event, id);
        return id;
    }

    /** The same key for every event: they share a partition and are consumed in the order sent. */
    private void send(Event event, UUID id) {
        kafka.send(event.topic(), "lot", event.json(id));
    }

    private void awaitConsumed(UUID eventId) {
        await().atMost(Duration.ofSeconds(60)).until(() -> jdbc
                .sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Long.class).single() == 1);
    }

    private ReminderJob jobAt(Instant now) {
        return new ReminderJob(reminders, notifications, texts, properties,
                new TransactionTemplate(transactionManager), Clock.fixed(now, ZoneOffset.UTC));
    }

    private UUID insertPending(Instant dueAt, String payload) {
        UUID lot = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO scheduled_reminder (id, reminder_type, subject_type, subject_id, seller_id, due_at,
                            payload)
                        VALUES (?, 'QUARANTINE_DECISION', 'QUARANTINE_LOT', ?, ?, ?, CAST(? AS jsonb))""")
                .params(UUID.randomUUID(), lot, NotificationEvents.SELLER, dueAt.atOffset(ZoneOffset.UTC), payload)
                .update();
        return lot;
    }

    private UUID insertPending(Instant dueAt) {
        return insertPending(dueAt, "{\"lotNumber\":\"QL-000001\",\"sku\":\"SKU-9\",\"quantity\":\"1\"}");
    }

    /** UC-ACTIVITY-006 AC1: created at T, pending with due time T + 14 days and the seller-safe snapshot. */
    @Test
    void uc006_ac1_aNewLotGetsAPendingReminder14DaysAfterItsCreation() {
        UUID lot = UUID.randomUUID();

        UUID event = send(created(lot));
        awaitConsumed(event);

        assertThat(reminder(lot)).singleElement().satisfies(r -> {
            assertThat(r.status()).isEqualTo("PENDING");
            assertThat(r.dueAt()).isEqualTo(DUE_AT);
            assertThat(r.sellerId()).isEqualTo(NotificationEvents.SELLER);
            assertThat(r.createdBy()).isEqualTo(event);
            assertThat(r.payload()).contains("QL-000007", "SKU-1", "IN-000042")
                    .doesNotContain(NotificationEvents.forbidden().toArray(String[]::new));
        });
        assertThat(sent(lot)).isEmpty();
    }

    /** UC-ACTIVITY-006 AC3 and AC6, BR-2 and BR-4: nothing before the due time, then exactly one. */
    @Test
    void uc006_ac3_ac6_theReminderFiresOnceAtItsDueTime() {
        UUID lot = UUID.randomUUID();
        awaitConsumed(send(created(lot)));

        jobAt(DUE_AT.minusMillis(1)).sendDue();
        assertThat(sent(lot)).isEmpty();

        jobAt(DUE_AT).sendDue();
        jobAt(DUE_AT).sendDue();
        jobAt(DUE_AT.plus(Duration.ofDays(30))).sendDue();

        assertThat(sent(lot)).singleElement().satisfies(n -> {
            assertThat(n.audienceKey()).isEqualTo("S:" + NotificationEvents.SELLER);
            assertThat(n.title()).isEqualTo("Decision still needed");
            assertThat(n.body()).isEqualTo("Quarantine lot QL-000007 still needs your decision: 3 x SKU-1.");
            assertThat(n.title() + n.body()).doesNotContain(NotificationEvents.forbidden().toArray(String[]::new));
            assertThat(n.linkType()).isEqualTo("QUARANTINE_LOT");
            assertThat(n.occurredAt()).isEqualTo(DUE_AT);
        });
        assertThat(reminder(lot)).singleElement().satisfies(r -> {
            assertThat(r.status()).isEqualTo("SENT");
            assertThat(r.sentAt()).isEqualTo(DUE_AT);
            assertThat(r.notificationId()).isEqualTo(sent(lot).getFirst().id());
            assertThat(sent(lot).getFirst().dedupKey()).startsWith("REMINDER:");
        });
    }

    /** UC-ACTIVITY-006 AC2 and BR-5: either decision cancels, and no reminder is ever created. */
    @Test
    void uc006_ac2_br5_aDecisionCancelsTheReminder() {
        UUID disposed = UUID.randomUUID();
        UUID returned = UUID.randomUUID();
        awaitConsumed(send(created(disposed)));
        awaitConsumed(send(created(returned)));

        UUID first = send(decided(disposed, "DISPOSE"));
        UUID second = send(decided(returned, "RETURN_TO_SELLER"));
        awaitConsumed(second);
        jobAt(DUE_AT.plus(Duration.ofDays(1))).sendDue();

        assertThat(sent(disposed)).isEmpty();
        assertThat(sent(returned)).isEmpty();
        assertThat(reminder(disposed)).singleElement().satisfies(r -> {
            assertThat(r.status()).isEqualTo("CANCELLED");
            assertThat(r.cancelledBy()).isEqualTo(first);
            assertThat(r.cancelledAt()).isNotNull();
        });
        assertThat(reminder(returned)).singleElement().extracting(Reminder::status).isEqualTo("CANCELLED");
        assertThat(jdbc.sql("SELECT count(*) FROM notification WHERE source_event_id IN (?, ?)")
                .params(first, second).query(Long.class).single()).isZero();
    }

    /** UC-ACTIVITY-006 AC5 and A2: the decision overtakes the creation and leaves a tombstone. */
    @Test
    void uc006_ac5_a2_aDecisionBeforeTheCreationLeavesNoReminder() {
        UUID lot = UUID.randomUUID();

        UUID decision = send(decided(lot, "DISPOSE"));
        awaitConsumed(send(created(lot)));
        jobAt(DUE_AT.plus(Duration.ofDays(1))).sendDue();

        assertThat(sent(lot)).isEmpty();
        assertThat(reminder(lot)).singleElement().satisfies(r -> {
            assertThat(r.status()).isEqualTo("CANCELLED");
            assertThat(r.cancelledBy()).isEqualTo(decision);
            assertThat(r.createdBy()).isNull();
        });
    }

    /** UC-ACTIVITY-006 A1: {@code SENT} is final. */
    @Test
    void uc006_a1_aDecisionAfterTheReminderChangesNothing() {
        UUID lot = UUID.randomUUID();
        awaitConsumed(send(created(lot)));
        jobAt(DUE_AT).sendDue();
        List<Reminder> before = reminder(lot);

        awaitConsumed(send(decided(lot, "DISPOSE")));

        assertThat(reminder(lot)).isEqualTo(before);
        assertThat(sent(lot)).hasSize(1);
    }

    /** UC-ACTIVITY-006 BR-2: also a repeat that the inbox no longer knows changes nothing. */
    @Test
    void uc006_br2_repeatedEventsKeepOneReminder() {
        UUID lot = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        send(created(lot), event);
        awaitConsumed(event);
        send(created(lot), event);
        send(created(lot));
        jdbc.sql("DELETE FROM processed_event WHERE event_id = ?").param(event).update();
        send(created(lot), event);
        awaitConsumed(event);
        assertThat(reminder(lot)).hasSize(1);
        jobAt(DUE_AT).sendDue();

        send(created(lot));
        send(decided(lot, "DISPOSE"));
        awaitConsumed(send(decided(lot, "DISPOSE")));
        jobAt(DUE_AT).sendDue();

        assertThat(reminder(lot)).singleElement().extracting(Reminder::status).isEqualTo("SENT");
        assertThat(sent(lot)).hasSize(1);
    }

    /** UC-ACTIVITY-006 A3: after days of downtime every overdue reminder is sent, over several batches. */
    @Test
    void uc006_a3_overdueRemindersAreSentInOneRun() {
        List<UUID> lots = IntStream.range(0, 5)
                .mapToObj(i -> insertPending(DUE_AT.minus(Duration.ofDays(i)))).toList();
        var small = new ReminderJob(reminders, notifications, texts,
                new ReminderProperties(Duration.ofDays(14), 2), new TransactionTemplate(transactionManager),
                Clock.fixed(DUE_AT.plus(Duration.ofDays(5)), ZoneOffset.UTC));

        small.sendDue();

        lots.forEach(lot -> assertThat(sent(lot)).hasSize(1));
    }

    /** UC-ACTIVITY-006 E2: a failing reminder stays pending and does not stop the ones after it. */
    @Test
    void uc006_e2_aFailingReminderDoesNotStopTheOthers() {
        UUID broken = insertPending(DUE_AT.minus(Duration.ofDays(2)), "{}");
        UUID other = insertPending(DUE_AT.minus(Duration.ofDays(1)));
        var oneByOne = new ReminderJob(reminders, notifications, texts,
                new ReminderProperties(Duration.ofDays(14), 1), new TransactionTemplate(transactionManager),
                Clock.fixed(DUE_AT, ZoneOffset.UTC));

        oneByOne.sendDue();

        assertThat(reminder(broken)).singleElement().extracting(Reminder::status).isEqualTo("PENDING");
        assertThat(sent(broken)).isEmpty();
        assertThat(sent(other)).hasSize(1);
    }

    /** UC-ACTIVITY-006 E2: notification and status are one transaction. */
    @Test
    void uc006_e2_aFailedStatusChangeRollsTheNotificationBackAndIsRetried() {
        UUID lot = insertPending(DUE_AT);
        executeAsOwner("""
                CREATE FUNCTION fail_send() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN RAISE EXCEPTION 'injected'; END $$;
                CREATE TRIGGER fail_send BEFORE UPDATE ON scheduled_reminder
                    FOR EACH ROW EXECUTE FUNCTION fail_send()""");
        try {
            jobAt(DUE_AT).sendDue();
            assertThat(sent(lot)).isEmpty();
        } finally {
            executeAsOwner("DROP TRIGGER fail_send ON scheduled_reminder; DROP FUNCTION fail_send()");
        }

        jobAt(DUE_AT).sendDue();

        assertThat(sent(lot)).hasSize(1);
    }

    /** UC-ACTIVITY-006 AC4: two instances running at once create one notification per reminder. */
    @Test
    void uc006_ac4_parallelInstancesSendEachReminderOnce() {
        List<UUID> lots = IntStream.range(0, 40).mapToObj(i -> insertPending(DUE_AT)).toList();

        CompletableFuture.allOf(CompletableFuture.runAsync(() -> jobAt(DUE_AT).sendDue()),
                CompletableFuture.runAsync(() -> jobAt(DUE_AT).sendDue())).join();

        lots.forEach(lot -> {
            assertThat(sent(lot)).hasSize(1);
            assertThat(reminder(lot)).singleElement().extracting(Reminder::status).isEqualTo("SENT");
        });
    }

    /** UC-ACTIVITY-006 E1: while a cancellation is not committed, the job leaves the reminder alone. */
    @Test
    void uc006_e1_theJobSkipsAReminderThatIsBeingCancelled() {
        UUID lot = insertPending(DUE_AT);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            reminders.cancel(lot, NotificationEvents.SELLER, UUID.randomUUID(), DUE_AT);
            CompletableFuture.runAsync(() -> jobAt(DUE_AT).sendDue()).join();
        });
        jobAt(DUE_AT).sendDue();

        assertThat(reminder(lot)).singleElement().extracting(Reminder::status).isEqualTo("CANCELLED");
        assertThat(sent(lot)).isEmpty();
    }

    /** UC-ACTIVITY-006 E1: a cancellation that meets a send waits for it and then leaves the reminder sent. */
    @Test
    void uc006_e1_aCancellationWaitsForTheSendAndChangesNothing() {
        UUID lot = insertPending(DUE_AT);
        UUID id = jdbc.sql("SELECT id FROM scheduled_reminder WHERE subject_id = ?").param(lot)
                .query(UUID.class).single();
        var cancellation = new CompletableFuture<?>[1];

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(reminders.lockPending(id)).isPresent();
            cancellation[0] = CompletableFuture.runAsync(
                    () -> reminders.cancel(lot, NotificationEvents.SELLER, UUID.randomUUID(), DUE_AT));
            await().atMost(Duration.ofSeconds(30)).until(() -> jdbc
                    .sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'")
                    .query(Long.class).single() > 0);
            reminders.markSent(id, null, DUE_AT);
        });
        cancellation[0].join();

        assertThat(reminder(lot)).singleElement().satisfies(r -> {
            assertThat(r.status()).isEqualTo("SENT");
            assertThat(r.cancelledAt()).isNull();
        });
    }

    /** UC-ACTIVITY-006 E3: an unusable event goes to the dead-letter topic and leaves nothing behind. */
    @Test
    void uc006_e3_eventsWithoutRequiredFieldsAreDeadLettered() {
        UUID lot = UUID.randomUUID();
        UUID noCreatedAt = UUID.randomUUID();
        UUID noSeller = UUID.randomUUID();
        String creation = created(lot).with(",\"createdAt\":\"2026-12-24T09:00:00.000Z\"", "").json(noCreatedAt);
        String decision = decided(lot, "DISPOSE")
                .with("\"sellerId\":\"" + NotificationEvents.SELLER + "\",", "").json(noSeller);
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            kafka.send(TOPIC, "lot", creation);
            kafka.send(TOPIC, "lot", decision);
            var values = new ArrayList<String>();
            await().atMost(Duration.ofSeconds(60)).until(() -> {
                KafkaTestSupport.poll(dlt, 1, Duration.ofSeconds(2)).stream()
                        .map(ConsumerRecord::value).forEach(values::add);
                return values.containsAll(List.of(creation, decision));
            });
        }
        assertThat(reminder(lot)).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id IN (?, ?)")
                .params(noCreatedAt, noSeller).query(Long.class).single()).isZero();
    }
}
