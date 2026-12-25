package com.wfp.activity.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.activity.common.security.Roles;
import com.wfp.activity.notification.NotificationEvents.Event;
import com.wfp.activity.support.IntegrationTestBase;
import com.wfp.activity.support.KafkaTestSupport;
import com.wfp.activity.support.TestTokens;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** UC-ACTIVITY-004 end to end: the producers' topics to {@code notification}, the inbox and the dead-letter topics. */
class EventNotificationIntegrationTest extends IntegrationTestBase {

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JdbcClient jdbc;
    @Autowired MockMvc mvc;

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM notification").update();
    }

    private record Row(String type, String audienceKey, String dedupKey, String linkType, UUID linkId,
                       String sourceType, String title, String body) {
    }

    private List<Row> rows(UUID eventId) {
        return jdbc.sql("""
                        SELECT type, audience_key, dedup_key, link_resource_type, link_resource_id, source_event_type,
                            title, body
                        FROM notification WHERE source_event_id = ?""")
                .param(eventId)
                .query((rs, i) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getObject(5, UUID.class), rs.getString(6), rs.getString(7), rs.getString(8)))
                .list();
    }

    private long inboxRows(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Long.class).single();
    }

    private UUID send(Event event) {
        UUID id = UUID.randomUUID();
        send(event, id);
        return id;
    }

    private void send(Event event, UUID id) {
        kafka.send(event.topic(), NotificationEvents.RESOURCE.toString(), event.json(id));
    }

    private Row await1(UUID eventId) {
        await().atMost(Duration.ofSeconds(60)).until(() -> !rows(eventId).isEmpty());
        assertThat(rows(eventId)).hasSize(1);
        assertThat(inboxRows(eventId)).isEqualTo(1);
        return rows(eventId).getFirst();
    }

    /** Every consumed type name, sent as its producer would, creates its notification with all columns. */
    @Test
    void uc004_everyConsumedEventCreatesItsNotification() {
        String seller = "S:" + NotificationEvents.SELLER;
        String applicant = "U:" + NotificationEvents.APPLICANT;
        record Case(Event event, String type, String audienceKey, String linkType) {
        }
        List<Case> cases = List.of(
                new Case(NotificationEvents.submitted(), "SELLER_APPLICATION_SUBMITTED", "R:ADMIN",
                        "SELLER_APPLICATION"),
                new Case(NotificationEvents.approved(), "SELLER_APPLICATION_APPROVED", applicant,
                        "SELLER_APPLICATION"),
                new Case(NotificationEvents.rejected(), "SELLER_APPLICATION_REJECTED", applicant,
                        "SELLER_APPLICATION"),
                new Case(NotificationEvents.received(), "INBOUND_COUNT_DIFFERENCE", seller, "INBOUND_SHIPMENT"),
                new Case(NotificationEvents.completed(), "INBOUND_COMPLETED", seller, "INBOUND_SHIPMENT"),
                new Case(NotificationEvents.lotCreated(), "QUARANTINE_DECISION_NEEDED", seller, "QUARANTINE_LOT"),
                new Case(NotificationEvents.lotDisposed(), "QUARANTINE_LOT_DISPOSED", seller, "QUARANTINE_LOT"),
                new Case(NotificationEvents.lowStock(), "LOW_STOCK", seller, "PRODUCT"),
                new Case(NotificationEvents.adjusted(), "STOCK_ADJUSTED", seller, "PRODUCT"),
                new Case(NotificationEvents.onHold(), "FULFILLMENT_ORDER_ON_HOLD", seller, "FULFILLMENT_ORDER"),
                new Case(NotificationEvents.shipped(), "FULFILLMENT_ORDER_SHIPPED", seller, "FULFILLMENT_ORDER"));

        List<UUID> ids = cases.stream().map(c -> send(c.event())).toList();

        for (int i = 0; i < cases.size(); i++) {
            Case expected = cases.get(i);
            UUID id = ids.get(i);
            Row row = await1(id);
            assertThat(row.type()).isEqualTo(expected.type());
            assertThat(row.audienceKey()).isEqualTo(expected.audienceKey());
            assertThat(row.linkType()).isEqualTo(expected.linkType());
            assertThat(row.linkId()).isEqualTo(NotificationEvents.RESOURCE);
            assertThat(row.dedupKey()).isEqualTo(id + ":" + expected.type());
            assertThat(row.sourceType()).isEqualTo(expected.event().type());
            assertThat(row.title() + row.body())
                    .doesNotContain(NotificationEvents.forbidden().toArray(String[]::new));
        }
    }

    /** UC-ACTIVITY-004 AC7 and A3: once per event, also when the inbox row has been purged. */
    @Test
    void uc004_ac7_theSameEventTwiceCreatesOneNotification() {
        Event event = NotificationEvents.shipped();
        UUID id = send(event);
        await1(id);

        send(event, id);
        await1(send(event)); // a later event of the same partition: the duplicate is done
        assertThat(rows(id)).hasSize(1);

        jdbc.sql("DELETE FROM processed_event WHERE event_id = ?").param(id).update();
        send(event, id);
        await().atMost(Duration.ofSeconds(60)).until(() -> inboxRows(id) == 1);
        assertThat(rows(id)).hasSize(1);
    }

    /** UC-ACTIVITY-004 AC3, A1, A2: ignored events leave no inbox row. */
    @Test
    void uc004_ac3_ignoredEventsLeaveNoTrace() {
        UUID noDifference = send(NotificationEvents.received()
                .with("\"hasDiscrepancy\":true", "\"hasDiscrepancy\":false"));
        Event cancelled = new Event("inbound.inbound-shipment.events", "inbound.InboundShipmentCancelled.v1", "{}");
        UUID other = send(cancelled);
        UUID decided = send(new Event("inventory.quarantine-lot.events",
                "inventory.QuarantineDispositionDecided.v1", "{}"));
        await1(send(NotificationEvents.completed()));
        await1(send(NotificationEvents.lotDisposed()));

        for (UUID id : List.of(noDifference, other, decided)) {
            assertThat(rows(id)).isEmpty();
            assertThat(inboxRows(id)).isZero();
        }
    }

    /** UC-ACTIVITY-004 E1 and E2: an unusable event goes to the topic's DLT; a long text does not fail. */
    @Test
    void uc004_e1_e2_unusableEventsAreDeadLetteredAndLongTextsAreCut() {
        UUID missing = UUID.randomUUID();
        UUID nul = UUID.randomUUID();
        Event shipped = NotificationEvents.shipped();
        String withoutCarrier = shipped.with("\"carrier\":\"Speedy\",", "").json(missing);
        String withNul = shipped.with("Speedy", "Spee\\u0000dy").json(nul);
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), shipped.topic() + ".dlt")) {
            kafka.send(shipped.topic(), "k", withoutCarrier);
            kafka.send(shipped.topic(), "k", withNul);
            var values = new ArrayList<String>();
            await().atMost(Duration.ofSeconds(60)).until(() -> {
                KafkaTestSupport.poll(dlt, 1, Duration.ofSeconds(2)).stream()
                        .map(ConsumerRecord::value).forEach(values::add);
                return values.containsAll(List.of(withoutCarrier, withNul));
            });
        }
        Stream.of(missing, nul).forEach(id -> {
            assertThat(rows(id)).isEmpty();
            assertThat(inboxRows(id)).isZero();
        });

        Row row = await1(send(NotificationEvents.rejected().with("The tax number is missing.", "r".repeat(1000))));
        assertThat(row.body()).hasSize(1000).endsWith("\u2026");
    }

    /**
     * UC-ACTIVITY-004 AC4 and BR-2: recipients are resolved from the token, so an Admin created later sees the one
     * application notification, and a seller's user sees the seller's one.
     */
    @Test
    void uc004_ac4_oneNotificationPerAudienceReadByWhoeverMatches() throws Exception {
        await1(send(NotificationEvents.submitted()));
        await1(send(NotificationEvents.completed()));

        list(TestTokens.token(UUID.randomUUID().toString(), List.of(Roles.ADMIN), null, null))
                .andExpect(jsonPath("$.content[*].type", contains("SELLER_APPLICATION_SUBMITTED")));
        list(TestTokens.token(UUID.randomUUID().toString(), List.of(Roles.ADMIN), null, null))
                .andExpect(jsonPath("$.content[*].type", contains("SELLER_APPLICATION_SUBMITTED")));
        list(TestTokens.token(UUID.randomUUID().toString(), List.of(Roles.SELLER),
                NotificationEvents.SELLER.toString(), null))
                .andExpect(jsonPath("$.content[*].type", contains("INBOUND_COMPLETED")));
        list(TestTokens.token(UUID.randomUUID().toString(), List.of(Roles.SELLER), UUID.randomUUID().toString(),
                null)).andExpect(jsonPath("$.content", empty()));
    }

    private ResultActions list(String token) throws Exception {
        return mvc.perform(get("/api/v1/notifications").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
    }
}
