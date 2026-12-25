package com.wfp.attachment.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.attachment.common.security.Roles;
import com.wfp.attachment.support.KafkaTestSupport;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * UC-ATTACHMENT-005. The events are sent to Kafka in the shape their producers write (inbound {@code ShipmentEvents},
 * fulfillment {@code OrderEvents}, inventory {@code QuarantineEvents}), with type names copied from events.md.
 */
class AttachmentLinkIntegrationTest extends AttachmentApiTestBase {

    private static final String INBOUND = "inbound.inbound-shipment.events";
    private static final String FULFILLMENT = "fulfillment.fulfillment-order.events";
    private static final String QUARANTINE = "inventory.quarantine-lot.events";
    private static final Instant INSPECTED_AT = Instant.parse("2026-12-01T10:00:00.123Z");
    private static final Instant PACKED_AT = Instant.parse("2026-12-02T11:00:00.456Z");
    private static final Instant LOT_AT = Instant.parse("2026-12-01T10:00:02.000Z");

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired MeterRegistry meters;
    @Autowired AttachmentCleanupJob cleanup;

    private String envelope(UUID eventId, String type, Object data) {
        return json.writeValueAsString(Map.of("specversion", "1.0", "id", eventId.toString(), "source", "/test",
                "type", type, "subject", UUID.randomUUID().toString(), "sellerid", seller.toString(), "data", data));
    }

    private static List<String> strings(UUID... ids) {
        return java.util.Arrays.stream(ids).map(UUID::toString).toList();
    }

    private String inspected(UUID eventId, UUID shipmentId, List<List<String>> linePhotos) {
        return envelope(eventId, "inbound.InboundShipmentInspected.v1", Map.of(
                "shipmentId", shipmentId.toString(), "shipmentNumber", "IN-1", "sellerId", seller.toString(),
                "warehouseId", UUID.randomUUID().toString(),
                "lines", linePhotos.stream().map(photos -> Map.of("lineId", UUID.randomUUID().toString(),
                        "acceptedQuantity", 1, "rejectedQuantity", 0, "rejections", List.of(),
                        "attachmentIds", photos)).toList(),
                "inspectedByUserId", UUID.randomUUID().toString(), "inspectedAt", "2026-12-01T10:00:00.123Z"));
    }

    private String packed(UUID eventId, UUID orderId, List<String> photos) {
        return envelope(eventId, "fulfillment.FulfillmentOrderPacked.v1", Map.of(
                "orderId", orderId.toString(), "orderNumber", "FO-1", "sellerId", seller.toString(),
                "orderType", "STANDARD", "unitIds", List.of(), "parcel", Map.of("weightGrams", 100),
                "attachmentIds", photos, "packedByUserId", UUID.randomUUID().toString(),
                "packedAt", "2026-12-02T11:00:00.456Z"));
    }

    private String lotCreated(UUID eventId, UUID lotId, List<String> photos) {
        return envelope(eventId, "inventory.QuarantineLotCreated.v1", Map.of(
                "lotId", lotId.toString(), "lotNumber", "QL-1", "sellerId", seller.toString(),
                "sourceType", "INSPECTION", "quantity", 1, "reasons", List.of(),
                "attachmentIds", photos, "createdAt", "2026-12-01T10:00:02.000Z"));
    }

    private void send(String topic, String event) {
        try {
            kafka.send(topic, "key", event).get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Sends the event and waits for its inbox row, which commits together with the links. */
    private void deliver(String topic, UUID eventId, String event) {
        send(topic, event);
        await().atMost(Duration.ofSeconds(30)).until(() -> processed(eventId) == 1);
    }

    private long processed(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Long.class).single();
    }

    private List<Map<String, Object>> references(UUID attachmentId) {
        return jdbc.sql("SELECT * FROM attachment_reference WHERE attachment_id = ? ORDER BY linked_at, id")
                .param(attachmentId).query().listOfRows();
    }

    private double rejected(String reason) {
        var counter = meters.find("attachment.link.rejected").tag("reason", reason).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void uc005_packedOrderLinksBothPhotosAtPackedAt() throws Exception {
        UUID first = staffUpload();
        UUID second = staffUpload();
        UUID order = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();

        deliver(FULFILLMENT, eventId, packed(eventId, order, strings(first, second)));

        for (UUID id : List.of(first, second)) {
            assertThat(row(id)).containsEntry("status", "LINKED")
                    .containsEntry("linked_at", Timestamp.from(PACKED_AT)).containsEntry("updated_by", null);
            assertThat(references(id)).singleElement().satisfies(reference -> assertThat(reference)
                    .containsEntry("resource_type", "FULFILLMENT_ORDER").containsEntry("resource_id", order)
                    .containsEntry("seller_id", seller).containsEntry("source_event_id", eventId)
                    .containsEntry("source_event_type", "fulfillment.FulfillmentOrderPacked.v1"));
            assertThat(audits(id, "DELETED")).isEmpty();
        }
    }

    @Test
    void uc005_inspectionLinksTheUnionOfAllLines() throws Exception {
        UUID first = staffUpload();
        UUID second = staffUpload();
        UUID third = staffUpload();
        UUID eventId = UUID.randomUUID();
        UUID shipment = UUID.randomUUID();

        // the same photo on two lines gives one reference
        deliver(INBOUND, eventId, inspected(eventId, shipment,
                List.of(strings(first, second), List.of(), strings(third, first))));

        for (UUID id : List.of(first, second, third)) {
            assertThat(row(id)).containsEntry("status", "LINKED")
                    .containsEntry("linked_at", Timestamp.from(INSPECTED_AT));
            assertThat(references(id)).singleElement().satisfies(reference -> assertThat(reference)
                    .containsEntry("resource_type", "INBOUND_SHIPMENT").containsEntry("resource_id", shipment));
        }
    }

    @Test
    void uc005_lotAddsAReferenceAndTheFirstOneStaysTheShipment() throws Exception {
        UUID photo = staffUpload();
        UUID shipment = UUID.randomUUID();
        UUID inspection = UUID.randomUUID();
        deliver(INBOUND, inspection, inspected(inspection, shipment, List.of(strings(photo))));
        Object version = row(photo).get("version");
        UUID created = UUID.randomUUID();

        deliver(QUARANTINE, created, lotCreated(created, UUID.randomUUID(), strings(photo)));

        assertThat(references(photo)).extracting(r -> r.get("resource_type"))
                .containsExactly("INBOUND_SHIPMENT", "QUARANTINE_LOT");
        assertThat(row(photo)).containsEntry("linked_at", Timestamp.from(INSPECTED_AT))
                .containsEntry("version", version);
        metadata(staffToken(Roles.WAREHOUSE_WORKER), photo).andExpect(status().isOk())
                .andExpect(jsonPath("$.resourceType").value("INBOUND_SHIPMENT"))
                .andExpect(jsonPath("$.resourceId").value(shipment.toString()));
    }

    @Test
    void uc005_lotArrivingBeforeTheInspectionStillLeavesTheShipmentFirst() throws Exception {
        UUID photo = staffUpload();
        UUID shipment = UUID.randomUUID();
        UUID created = UUID.randomUUID();
        deliver(QUARANTINE, created, lotCreated(created, UUID.randomUUID(), strings(photo)));
        assertThat(row(photo)).containsEntry("linked_at", Timestamp.from(LOT_AT));
        UUID inspection = UUID.randomUUID();

        deliver(INBOUND, inspection, inspected(inspection, shipment, List.of(strings(photo))));

        metadata(staffToken(Roles.ADMIN), photo)
                .andExpect(jsonPath("$.resourceType").value("INBOUND_SHIPMENT"))
                .andExpect(jsonPath("$.resourceId").value(shipment.toString()));
    }

    @Test
    void uc005_e1_idsThatCannotBeLinkedAreCountedAndTheOthersAreLinked() throws Exception {
        UUID good = staffUpload();
        UUID foreign = staffUpload();
        jdbc.sql("UPDATE attachment SET seller_id = :other, object_key = :other || '/' || id WHERE id = :id")
                .param("other", UUID.randomUUID()).param("id", foreign).update();
        UUID deleted = sellerUpload();
        remove(sellerToken(), deleted).andExpect(status().isNoContent());
        UUID uploading = staffUpload();
        backToUploading(uploading);
        double unknownBefore = rejected("unknown");
        double foreignBefore = rejected("seller_mismatch");
        double deletedBefore = rejected("deleted");
        double uploadingBefore = rejected("uploading");
        UUID eventId = UUID.randomUUID();

        // the inbox row shows that the event was acknowledged, not dead-lettered
        deliver(FULFILLMENT, eventId, packed(eventId, UUID.randomUUID(),
                strings(UUID.randomUUID(), foreign, deleted, uploading, good)));

        assertThat(rejected("unknown")).isEqualTo(unknownBefore + 1);
        assertThat(rejected("seller_mismatch")).isEqualTo(foreignBefore + 1);
        assertThat(rejected("deleted")).isEqualTo(deletedBefore + 1);
        assertThat(rejected("uploading")).isEqualTo(uploadingBefore + 1);
        assertThat(row(good)).containsEntry("status", "LINKED");
        assertThat(row(foreign)).containsEntry("status", "UPLOADED");
        assertThat(row(deleted)).containsEntry("status", "DELETED");
        assertThat(row(uploading)).containsEntry("status", "UPLOADING");
        assertThat(List.of(foreign, deleted, uploading)).allSatisfy(id -> assertThat(references(id)).isEmpty());
    }

    @Test
    void uc005_a2_eventWithoutPhotosOnlyWritesTheInboxRow() {
        UUID eventId = UUID.randomUUID();

        deliver(FULFILLMENT, eventId, packed(eventId, UUID.randomUUID(), List.of()));

        assertThat(jdbc.sql("SELECT count(*) FROM attachment_reference WHERE source_event_id = ?").param(eventId)
                .query(Long.class).single()).isZero();
    }

    @Test
    void uc005_a3_duplicateDeliveryCreatesNoSecondReference() throws Exception {
        UUID photo = staffUpload();
        UUID order = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        deliver(FULFILLMENT, eventId, packed(eventId, order, strings(photo)));

        send(FULFILLMENT, packed(eventId, order, strings(photo)));
        // also after the inbox row was purged
        jdbc.sql("DELETE FROM processed_event WHERE event_id = ?").param(eventId).update();
        deliver(FULFILLMENT, eventId, packed(eventId, order, strings(photo)));

        assertThat(references(photo)).hasSize(1);
        assertThat(row(photo)).containsEntry("status", "LINKED");
    }

    @Test
    void uc005_otherEventTypesAreIgnoredWithoutAnInboxRow() {
        UUID ignored = UUID.randomUUID();
        send(FULFILLMENT, envelope(ignored, "fulfillment.FulfillmentOrderShipped.v1", Map.of("carrier", "x")));
        UUID marker = UUID.randomUUID();
        deliver(FULFILLMENT, marker, packed(marker, UUID.randomUUID(), List.of())); // same partition, so after it

        assertThat(processed(ignored)).isZero();
    }

    @Test
    void uc005_br3_linkedAttachmentCannotBeDeletedAndIsNeverCleanedUp() throws Exception {
        UUID photo = sellerUpload();
        UUID eventId = UUID.randomUUID();
        deliver(FULFILLMENT, eventId, packed(eventId, UUID.randomUUID(), strings(photo)));

        remove(sellerToken(), photo).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ATTACHMENT_LINKED"));
        jdbc.sql("UPDATE attachment SET created_at = now() - interval '30 days' WHERE id = ?").param(photo).update();
        cleanup.run();

        assertThat(row(photo)).containsEntry("status", "LINKED");
        assertThat(objectExists(photo)).isTrue();
    }

    @Test
    void uc005_e2_eventWithoutSellerIdIsDeadLetteredAtOnce() throws Exception {
        UUID photo = staffUpload();
        UUID eventId = UUID.randomUUID();
        String broken = packed(eventId, UUID.randomUUID(), strings(photo)).replace("\"sellerId\"", "\"other\"");

        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), FULFILLMENT + ".dlt")) {
            send(FULFILLMENT, broken);
            var records = new ArrayList<ConsumerRecord<String, String>>();
            await().atMost(Duration.ofSeconds(40)).until(() -> {
                records.addAll(KafkaTestSupport.poll(dlt, 1, Duration.ofSeconds(2)));
                return records.stream().map(ConsumerRecord::value).toList().contains(broken);
            });
        }
        assertThat(processed(eventId)).isZero();
        assertThat(row(photo)).containsEntry("status", "UPLOADED");
    }
}
