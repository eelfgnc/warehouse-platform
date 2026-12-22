package com.wfp.catalog.product;

import static com.wfp.catalog.product.ProductTestSupport.body;
import static com.wfp.catalog.product.ProductTestSupport.sellerToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.wfp.catalog.support.IntegrationTestBase;
import com.wfp.catalog.support.KafkaTestSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * UC-CATALOG-005 (lock the tracking mode). Events are sent to the real topic, with the names copied from events.md.
 * Test names cite the acceptance criterion (AC), alternative (A) or error flow (E).
 */
class TrackingModeLockIntegrationTest extends IntegrationTestBase {

    private static final String TOPIC = "inbound.inbound-shipment.events";
    private static final String SUBMITTED = "inbound.InboundShipmentSubmitted.v1";
    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final Duration LIMIT = Duration.ofSeconds(30);

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired TransactionTemplate tx;

    UUID seller;
    UUID shipment;
    String token;

    @BeforeEach
    void newSeller() {
        seller = UUID.randomUUID();
        shipment = UUID.randomUUID();
        token = sellerToken(seller);
    }

    private UUID product() throws Exception {
        return ProductTestSupport.createProduct(mvc, json, token, body("L-" + UUID.randomUUID().toString().substring(0, 8)));
    }

    private static String line(UUID productId, String mode) {
        return """
                {"lineId":"%s","productId":"%s","sku":"X","trackingMode":"%s","expectedQuantity":5}"""
                .formatted(UUID.randomUUID(), productId, mode);
    }

    private String event(UUID eventId, String type, String... lines) {
        return """
                {"specversion":"1.0","id":"%s","source":"/inbound-service","type":"%s","subject":"%s",
                 "time":"2026-12-07T14:03:22.123Z","datacontenttype":"application/json","sellerid":"%s",
                 "traceparent":"00-%s-00f067aa0ba902b7-01",
                 "data":{"shipmentId":"%s","shipmentNumber":"INB-1","sellerId":"%s","warehouseId":"%s",
                         "lines":[%s],"packageCount":0,"packages":[],"submittedAt":"2026-12-07T14:03:22.123Z"}}
                """.formatted(eventId, type, shipment, seller, TRACE_ID, shipment, seller, UUID.randomUUID(),
                String.join(",", lines));
    }

    private UUID submit(String... lines) {
        UUID eventId = UUID.randomUUID();
        kafka.send(TOPIC, shipment.toString(), event(eventId, SUBMITTED, lines));
        return eventId;
    }

    private void awaitProcessed(UUID eventId) {
        await().atMost(LIMIT).until(() -> processed(eventId));
    }

    private boolean processed(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Long.class).single() == 1;
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.sql("SELECT * FROM product WHERE id = ?").param(id).query().singleRow();
    }

    private List<JsonNode> envelopes(UUID id, String eventType) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? AND event_type = ? ORDER BY seq")
                .params(id.toString(), eventType).query(String.class).list().stream().map(json::readTree).toList();
    }

    private List<JsonNode> updates(UUID id) {
        return envelopes(id, "catalog.ProductUpdated.v1");
    }

    private List<JsonNode> restoreAudits(UUID id) {
        return envelopes(id, "audit.AuditRecorded.v1").stream().map(e -> e.path("data"))
                .filter(d -> d.path("action").asString().equals("TRACKING_MODE_RESTORED")).toList();
    }

    private void assertUntouched(UUID id) {
        assertThat(row(id)).containsEntry("tracking_mode_locked", false).containsEntry("version", 0L);
        assertThat(updates(id)).isEmpty();
    }

    /** Sends the message and returns the ERROR log lines written until it arrived on the dead-letter topic. */
    private List<String> sendUntilDeadLettered(String message) {
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        var root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        root.addAppender(appender);
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC + ".dlt")) {
            kafka.send(TOPIC, shipment.toString(), message);
            var values = new ArrayList<String>();
            await().atMost(LIMIT).until(() -> {
                KafkaTestSupport.poll(dlt, 1, Duration.ofSeconds(1)).forEach(r -> values.add(r.value()));
                return values.contains(message);
            });
        } finally {
            root.detachAppender(appender);
        }
        return appender.list.stream().filter(e -> e.getLevel() == Level.ERROR)
                .map(ILoggingEvent::getFormattedMessage).filter(m -> m.contains("key=" + shipment)).toList();
    }

    private void assertDeadLetteredWithoutRetry(List<String> errors) {
        // NonRetryableEventException is configured as not retryable (IdempotentConsumerIntegrationTest counts deliveries)
        assertThat(errors).hasSize(1);
        assertThat(errors.getFirst()).contains("Dead-lettering", TOPIC, "cause=NonRetryableEventException");
    }

    @Test
    void ac1_locksEveryUnlockedProductAndPublishesProductUpdated() throws Exception {
        UUID first = product();
        UUID second = product();
        UUID notInShipment = product();

        awaitProcessed(submit(line(first, "QUANTITY"), line(second, "QUANTITY"), line(first, "QUANTITY")));

        for (UUID id : List.of(first, second)) {
            var row = row(id);
            assertThat(row).containsEntry("tracking_mode_locked", true).containsEntry("tracking_mode", "QUANTITY")
                    .containsEntry("tracking_mode_locked_by_shipment_id", shipment).containsEntry("version", 1L)
                    .containsEntry("updated_by", null);
            assertThat(row.get("tracking_mode_locked_at")).isNotNull().isEqualTo(row.get("updated_at"));
            assertThat(updates(id)).hasSize(1);
            JsonNode envelope = updates(id).getFirst();
            assertThat(envelope.path("traceparent").asString()).contains(TRACE_ID);
            JsonNode data = envelope.path("data");
            assertThat(data.path("changedFields").valueStream().map(JsonNode::asString))
                    .containsExactly("trackingModeLocked");
            assertThat(data.path("trackingModeLocked").asBoolean()).isTrue();
            assertThat(data.path("version").asLong()).isEqualTo(1);
            assertThat(restoreAudits(id)).isEmpty();
        }
        assertUntouched(notInShipment);
    }

    @Test
    void ac2_restoresTheSubmittedModeAndAuditsItAsSystem() throws Exception {
        UUID id = product();

        awaitProcessed(submit(line(id, "SERIALIZED")));

        assertThat(row(id)).containsEntry("tracking_mode", "SERIALIZED").containsEntry("tracking_mode_locked", true);
        assertThat(updates(id)).hasSize(1);
        JsonNode data = updates(id).getFirst().path("data");
        assertThat(data.path("changedFields").valueStream().map(JsonNode::asString))
                .containsExactly("trackingMode", "trackingModeLocked");
        assertThat(data.path("trackingMode").asString()).isEqualTo("SERIALIZED");
        assertThat(restoreAudits(id)).hasSize(1);
        JsonNode audit = restoreAudits(id).getFirst();
        assertThat(audit.path("actorId").asString()).isEqualTo("system:catalog-service");
        assertThat(audit.path("actorRoles").valueStream().map(JsonNode::asString)).containsExactly("SYSTEM");
        assertThat(audit.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(audit.path("resourceType").asString()).isEqualTo("PRODUCT");
        assertThat(audit.path("details")).isEqualTo(json.readTree("""
                {"previousTrackingMode":"QUANTITY","restoredTrackingMode":"SERIALIZED","shipmentId":"%s"}"""
                .formatted(shipment)));
    }

    @Test
    void ac3_alreadyLockedWithTheSameMode_noWriteAndNoEvent() throws Exception {
        UUID id = product();
        awaitProcessed(submit(line(id, "QUANTITY")));
        var before = row(id);

        shipment = UUID.randomUUID();
        awaitProcessed(submit(line(id, "QUANTITY")));

        assertThat(row(id)).isEqualTo(before);
        assertThat(updates(id)).hasSize(1);
    }

    @Test
    void ac4_sameEventTwice_changesNothingTheSecondTime() throws Exception {
        UUID id = product();
        String message = event(UUID.randomUUID(), SUBMITTED, line(id, "SERIALIZED"));
        kafka.send(TOPIC, shipment.toString(), message);
        kafka.send(TOPIC, shipment.toString(), message);
        awaitProcessed(submit(line(id, "SERIALIZED"))); // same key, so it is handled after both

        assertThat(row(id)).containsEntry("version", 1L);
        assertThat(updates(id)).hasSize(1);
        assertThat(restoreAudits(id)).hasSize(1);
    }

    @Test
    void ac5_e1_unknownOrForeignProduct_isDeadLetteredAndNothingIsCommitted() throws Exception {
        UUID own = product();
        String ownerToken = token;
        token = sellerToken(UUID.randomUUID());
        UUID foreign = product();
        token = ownerToken;

        for (UUID bad : List.of(UUID.randomUUID(), foreign)) {
            shipment = UUID.randomUUID();
            UUID eventId = UUID.randomUUID();
            assertDeadLetteredWithoutRetry(sendUntilDeadLettered(
                    event(eventId, SUBMITTED, line(own, "QUANTITY"), line(bad, "QUANTITY"))));
            assertThat(processed(eventId)).isFalse();
        }
        assertUntouched(own);
        assertUntouched(foreign);
    }

    @Test
    void e2_lockedWithAnotherMode_isDeadLetteredAndNothingIsCommitted() throws Exception {
        UUID locked = product();
        UUID other = product();
        awaitProcessed(submit(line(locked, "QUANTITY")));

        shipment = UUID.randomUUID();
        assertDeadLetteredWithoutRetry(sendUntilDeadLettered(
                event(UUID.randomUUID(), SUBMITTED, line(other, "QUANTITY"), line(locked, "SERIALIZED"))));

        assertThat(row(locked)).containsEntry("tracking_mode", "QUANTITY").containsEntry("version", 1L);
        assertUntouched(other);
    }

    @Test
    void tl9_unusablePayload_isDeadLetteredWithoutRetry() throws Exception {
        UUID id = product();
        String valid = event(UUID.randomUUID(), SUBMITTED, line(id, "QUANTITY"));

        for (String bad : List.of(
                valid.replace("\"trackingMode\":\"QUANTITY\"", "\"trackingMode\":\"HOLOGRAM\""),
                valid.replace("\"trackingMode\":\"QUANTITY\",", ""),
                valid.replace("\"lines\"", "\"other\""),
                event(UUID.randomUUID(), SUBMITTED), // no lines
                event(UUID.randomUUID(), SUBMITTED, "null"),
                event(UUID.randomUUID(), SUBMITTED, line(id, "QUANTITY"), line(id, "SERIALIZED")))) {
            assertDeadLetteredWithoutRetry(sendUntilDeadLettered(bad));
        }
        assertUntouched(id);
    }

    @Test
    void otherEventsOfTheTopic_areIgnored() throws Exception {
        UUID id = product();
        UUID cancelled = UUID.randomUUID();
        kafka.send(TOPIC, shipment.toString(),
                event(cancelled, "inbound.InboundShipmentCancelled.v1", line(id, "SERIALIZED")));
        awaitProcessed(submit(line(id, "QUANTITY")));

        assertThat(processed(cancelled)).isFalse();
        assertThat(row(id)).containsEntry("tracking_mode", "QUANTITY").containsEntry("version", 1L);
    }

    @Test
    void a4_inactiveProduct_isLockedToo() throws Exception {
        UUID id = product();
        mvc.perform(post("/api/v1/products/" + id + "/deactivate").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isOk());

        awaitProcessed(submit(line(id, "QUANTITY")));

        assertThat(row(id)).containsEntry("tracking_mode_locked", true).containsEntry("active", false);
    }

    @Test
    void ac6_afterTheLock_updateWithAnotherModeIsRejected() throws Exception {
        UUID id = product();
        awaitProcessed(submit(line(id, "QUANTITY")));

        put(id, "SERIALIZED", 1).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRACKING_MODE_LOCKED"));
    }

    @Test
    void e3_sellerUpdateInProgress_theEventWaitsAndRestoresTheSubmittedMode() throws Exception {
        UUID id = product();
        UUID eventId = tx.execute(s -> {
            // an uncommitted seller edit holds the row; the handler must wait for it and see its result
            jdbc.sql("UPDATE product SET tracking_mode = 'SERIALIZED', version = version + 1 WHERE id = ?").param(id)
                    .update();
            UUID sent = submit(line(id, "QUANTITY"));
            // wait until the handler is really blocked by the row lock, then commit
            await().atMost(LIMIT).until(() -> lockWaiters() > 0);
            return sent;
        });
        awaitProcessed(eventId);

        assertThat(row(id)).containsEntry("tracking_mode", "QUANTITY").containsEntry("version", 2L);
        assertThat(restoreAudits(id)).hasSize(1);
        put(id, "QUANTITY", 1).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
    }

    /** The application role sees the wait state of its own sessions. */
    private long lockWaiters() {
        return jdbc.sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND datname = current_database()")
                .query(Long.class).single();
    }

    private ResultActions put(UUID id, String mode, long version) throws Exception {
        String content = body("P-" + id.toString().substring(24), "Changed").replace("QUANTITY", mode)
                .replace("}", ",\"version\":" + version + "}");
        return mvc.perform(MockMvcRequestBuilders.put("/api/v1/products/" + id)
                .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON).content(content));
    }
}
