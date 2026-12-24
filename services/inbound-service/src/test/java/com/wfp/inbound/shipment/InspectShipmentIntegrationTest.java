package com.wfp.inbound.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.wfp.inbound.common.idempotency.IdempotencyService;
import com.wfp.inbound.support.TestTokens;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/**
 * UC-INBOUND-009 (record inspection), with its results in UC-INBOUND-006 and 007. attachment-service is a stub of the
 * contract of UC-ATTACHMENT-004. A test name starts with the use case, then criterion (ac, in the order of the use
 * case), flow (a, e) or rule (br).
 */
class InspectShipmentIntegrationTest extends ShipmentTestBase {

    private static final String OPS = "/api/v1/ops/inbound-shipments";
    private static final String INSPECTED = "inbound.InboundShipmentInspected.v1";
    private static final String COMPLETED = "inbound.InboundShipmentCompleted.v1";

    private enum Mode { NORMAL, DOWN, MISSING_ENTRY, NOT_JSON }

    private record Call(String authorization, String body) {
    }

    private static final HttpServer ATTACHMENTS = stub();
    private static final Set<UUID> KNOWN = ConcurrentHashMap.newKeySet();
    private static final List<Call> CALLS = new CopyOnWriteArrayList<>();
    private static volatile Mode mode = Mode.NORMAL;

    @DynamicPropertySource
    static void attachmentService(DynamicPropertyRegistry registry) {
        registry.add("inbound.attachment.url", () -> "http://localhost:" + ATTACHMENTS.getAddress().getPort());
    }

    @AfterAll
    static void stopStub() {
        ATTACHMENTS.stop(0);
    }

    private final UUID staffId = UUID.randomUUID();
    private String worker;
    private String manager;
    private UUID quarantine;

    @BeforeEach
    void staffAndLocation() {
        mode = Mode.NORMAL;
        CALLS.clear();
        worker = staffToken("WAREHOUSE_WORKER", warehouse);
        manager = staffToken("WAREHOUSE_MANAGER", warehouse);
        quarantine = location(warehouse, "QUARANTINE", true);
    }

    // ---- main flow

    @Test
    void uc009_ac1_ac2_ac15_br2_br5_br10_aMixedInspectionIsRecorded() throws Exception {
        JsonNode shipment = received(10, 5);
        UUID photo = attachment();
        String body = body(shipment, quarantine,
                line(shipment, 0, 7, 3, rejections(rejection("DAMAGED", 2, null), rejection("OTHER", 1, "Smells")),
                        "[\"" + photo + "\"]", null),
                line(shipment, 1, 3, 2, rejections(rejection("DEFECTIVE", 2, null)), null, null));

        JsonNode answer = read(inspect(worker, shipment, body).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INSPECTED"))
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.inspectedByUserId").value(staffId.toString()))
                .andExpect(jsonPath("$.quarantineLocationId").value(quarantine.toString()))
                .andExpect(jsonPath("$.completedAt").doesNotExist())
                .andExpect(jsonPath("$.lines[0].acceptedQuantity").value(7))
                .andExpect(jsonPath("$.lines[0].rejectedQuantity").value(3))
                .andExpect(jsonPath("$.lines[0].remainingPutAwayQuantity").value(7))
                .andExpect(jsonPath("$.lines[0].units").isEmpty()));
        JsonNode units = answer.at("/lines/1/units");
        assertThat(units).hasSize(5);
        assertThat(values(units, "barcode")).doesNotHaveDuplicates().isSorted()
                .allMatch(b -> b.matches("^IU[0-9]{10}$"));
        assertThat(values(units, "unitId")).doesNotHaveDuplicates();
        assertThat(values(units, "outcome")).containsExactly("ACCEPTED", "ACCEPTED", "ACCEPTED", "REJECTED",
                "REJECTED");
        assertThat(values(units, "index")).containsExactly("0", "1", "2", "3", "4");

        // one call, for the shipment's seller, with the staff member's own token (TL-25)
        assertThat(CALLS).hasSize(1);
        assertThat(CALLS.getFirst().authorization()).isEqualTo(worker);
        assertThat(json.readTree(CALLS.getFirst().body())).isEqualTo(json.readTree(
                "{\"sellerId\":\"" + sellerId + "\",\"attachmentIds\":[\"" + photo + "\"]}"));

        // UC-INBOUND-007: the staff detail shows what was recorded
        assertThat(read(send(get(OPS + "/" + id(shipment)), manager, null).andExpect(status().isOk())))
                .isEqualTo(answer);
        assertThat(answer.at("/quarantineLocationCode").asString()).isEqualTo("LOC");
        assertThat(answer.at("/lines/0/rejections")).isEqualTo(json.readTree(
                "[{\"reasonCode\":\"DAMAGED\",\"quantity\":2},{\"reasonCode\":\"OTHER\",\"quantity\":1,"
                        + "\"note\":\"Smells\"}]"));
        assertThat(answer.at("/lines/0/attachmentIds/0").asString()).isEqualTo(photo.toString());

        List<JsonNode> events = outbox(shipment, INSPECTED);
        assertThat(events).hasSize(1);
        assertThat(events.getFirst().get("sellerid").asString()).isEqualTo(sellerId.toString());
        JsonNode data = events.getFirst().get("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("shipmentId", "shipmentNumber", "sellerId",
                "warehouseId", "lines", "quarantineLocationId", "inspectedByUserId", "inspectedAt");
        assertThat(data.get("inspectedAt")).isEqualTo(answer.get("inspectedAt"));
        assertThat(data.at("/lines/0")).isEqualTo(json.readTree("{\"lineId\":\"" + lineId(shipment, 0)
                + "\",\"productId\":\"" + mug + "\",\"sku\":\"MUG\",\"trackingMode\":\"QUANTITY\","
                + "\"acceptedQuantity\":7,\"rejectedQuantity\":3,\"acceptedUnits\":[],\"rejectedUnits\":[],"
                + "\"rejections\":[{\"reasonCode\":\"DAMAGED\",\"quantity\":2},{\"reasonCode\":\"OTHER\","
                + "\"quantity\":1,\"note\":\"Smells\"}],\"attachmentIds\":[\"" + photo + "\"]}"));
        assertThat(data.at("/lines/1/acceptedUnits")).hasSize(3);
        assertThat(data.at("/lines/1/rejectedUnits")).hasSize(2);
        assertThat(data.at("/lines/1/acceptedUnits/0").propertyNames()).containsExactlyInAnyOrder("unitId",
                "barcode");
        assertThat(data.at("/lines/1/acceptedUnits/0/unitId")).isEqualTo(units.at("/0/unitId"));
        assertThat(data.at("/lines/1/acceptedUnits/0/barcode")).isEqualTo(units.at("/0/barcode"));
        assertThat(outbox(shipment, COMPLETED)).isEmpty();

        List<JsonNode> audit = audit(shipment);
        assertThat(audit).hasSize(1);
        assertThat(audit.getFirst().get("actorId").asString()).isEqualTo(staffId.toString());
        assertThat(audit.getFirst().get("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(audit.getFirst().get("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(audit.getFirst().get("details")).isEqualTo(json.readTree("{\"shipmentNumber\":\""
                + number(shipment) + "\",\"lines\":["
                + "{\"sku\":\"MUG\",\"acceptedQuantity\":7,\"rejectedQuantity\":3,\"rejections\":["
                + "{\"reasonCode\":\"DAMAGED\",\"quantity\":2},{\"reasonCode\":\"OTHER\",\"quantity\":1}]},"
                + "{\"sku\":\"PHONE\",\"acceptedQuantity\":3,\"rejectedQuantity\":2,\"rejections\":["
                + "{\"reasonCode\":\"DEFECTIVE\",\"quantity\":2}]}]}"));
    }

    // UC-INBOUND-006: the seller detail shows results, reasons, photos and barcodes, without warehouse data
    @Test
    void uc006_ac3_ac4_theSellerSeesTheResultWithoutWarehouseData() throws Exception {
        JsonNode shipment = received(10, 2);
        UUID photo = attachment();
        JsonNode staff = read(inspect(worker, shipment, body(shipment, quarantine,
                line(shipment, 0, 9, 1, rejections(rejection("OTHER", 1, "Wet")), "[\"" + photo + "\"]", null),
                line(shipment, 1, 1, 1, rejections(rejection("DAMAGED", 1, null)), null,
                        units(unit("ACCEPTED", "SN-1", null), unit("REJECTED", null, "DAMAGED")))))
                .andExpect(status().isOk()));

        for (String token : List.of(seller, admin)) {
            String view = send(get(PATH + "/" + id(shipment)), token, null).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            JsonNode detail = json.readTree(view);
            assertThat(detail.at("/lines/0/rejections"))
                    .isEqualTo(json.readTree("[{\"reasonCode\":\"OTHER\",\"quantity\":1,\"note\":\"Wet\"}]"));
            assertThat(detail.at("/lines/0/attachmentIds/0").asString()).isEqualTo(photo.toString());
            assertThat(detail.at("/lines/0/units")).isEmpty();
            assertThat(detail.at("/lines/1/units")).isEqualTo(json.readTree(
                    "[{\"barcode\":" + staff.at("/lines/1/units/0/barcode")
                            + ",\"manufacturerSerial\":\"SN-1\",\"outcome\":\"ACCEPTED\"},{\"barcode\":"
                            + staff.at("/lines/1/units/1/barcode")
                            + ",\"outcome\":\"REJECTED\",\"reasonCode\":\"DAMAGED\"}]"));
            assertThat(view).doesNotContain("warehouse", "quarantine", "location", "unitId", "ByUserId",
                    staffId.toString(), warehouse.toString(), quarantine.toString());
        }
    }

    @Test
    void uc009_ac3_a5_br8_aReplayReturnsTheSameBarcodes() throws Exception {
        JsonNode shipment = received(1, 3);
        String body = body(shipment, null, line(shipment, 0, 1, 0), line(shipment, 1, 3, 0));
        String key = UUID.randomUUID().toString();

        JsonNode first = read(inspect(worker, shipment, body, key).andExpect(status().isOk()));
        JsonNode replay = read(inspect(worker, shipment, body, key).andExpect(status().isOk()));

        assertThat(replay).isEqualTo(first);
        assertThat(count("inbound_unit")).isEqualTo(3);
        assertThat(outbox(shipment, INSPECTED)).hasSize(1);
        assertThat(audit(shipment)).hasSize(1);
        inspect(worker, shipment, body(shipment, null, line(shipment, 0, 1, 0), line(shipment, 1, 3, 0))
                .replace("\"version\":2", "\"version\":3"), key).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void uc009_ac4_br6_br7_unitsKeepTheOrderOfTheRequest() throws Exception {
        JsonNode shipment = received(1, 3);
        JsonNode answer = read(inspect(worker, shipment, body(shipment, quarantine, line(shipment, 0, 1, 0),
                line(shipment, 1, 2, 1, rejections(rejection("DAMAGED", 1, null)), null,
                        units(unit("ACCEPTED", "S1", null), unit("REJECTED", null, "DAMAGED"),
                                unit("ACCEPTED", "S2", null))))).andExpect(status().isOk()));

        JsonNode units = answer.at("/lines/1/units");
        assertThat(values(units, "outcome")).containsExactly("ACCEPTED", "REJECTED", "ACCEPTED");
        assertThat(values(units, "barcode")).doesNotHaveDuplicates().isSorted();
        assertThat(units.at("/0/manufacturerSerial").asString()).isEqualTo("S1");
        assertThat(units.at("/1/reasonCode").asString()).isEqualTo("DAMAGED");
        assertThat(units.at("/1/manufacturerSerial").isMissingNode()).isTrue();
        assertThat(units.at("/2/manufacturerSerial").asString()).isEqualTo("S2");

        JsonNode data = outbox(shipment, INSPECTED).getFirst().at("/data/lines/1");
        assertThat(data.at("/acceptedUnits/0/manufacturerSerial").asString()).isEqualTo("S1");
        assertThat(data.at("/acceptedUnits/1/manufacturerSerial").asString()).isEqualTo("S2");
        assertThat(data.at("/rejectedUnits/0/reasonCode").asString()).isEqualTo("DAMAGED");
        assertThat(data.at("/rejectedUnits/0/barcode")).isEqualTo(units.at("/1/barcode"));
    }

    @Test
    void uc009_ac7_a4_a1_withoutUnitsTheAcceptedOnesComeFirst() throws Exception {
        JsonNode shipment = received(1, 3);
        JsonNode answer = read(inspect(manager, shipment, body(shipment, quarantine, line(shipment, 0, 1, 0),
                line(shipment, 1, 2, 1, rejections(rejection("EXPIRED", 1, null)), null, null)))
                .andExpect(status().isOk()));
        assertThat(values(answer.at("/lines/1/units"), "outcome")).containsExactly("ACCEPTED", "ACCEPTED", "REJECTED");
        assertThat(answer.at("/lines/1/units/2/reasonCode").isMissingNode()).isTrue();
    }

    @Test
    void uc009_a1_a3_nothingRejectedNeedsNoLocationAndALineWithNothingReceivedHasNoUnits() throws Exception {
        JsonNode shipment = received(5, 0);
        inspect(worker, shipment, body(shipment, UUID.randomUUID(), line(shipment, 0, 5, 0), line(shipment, 1, 0, 0)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INSPECTED"))
                .andExpect(jsonPath("$.quarantineLocationId").doesNotExist())
                .andExpect(jsonPath("$.lines[1].units").isEmpty());
        assertThat(outbox(shipment, INSPECTED).getFirst().get("data").has("quarantineLocationId")).isFalse();
    }

    @Test
    void uc009_ac1_ac14_ac15_a2_br9_withNothingAcceptedTheShipmentIsCompleted() throws Exception {
        JsonNode shipment = received(4, 1);
        JsonNode answer = read(inspect(worker, shipment, body(shipment, quarantine,
                line(shipment, 0, 0, 4, rejections(rejection("WRONG_ITEM", 4, null)), null, null),
                line(shipment, 1, 0, 1, rejections(rejection("MISSING_PARTS", 1, null)), null, null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.completedByUserId").value(staffId.toString())));
        assertThat(answer.get("completedAt")).isEqualTo(answer.get("inspectedAt"));

        List<String> types = jdbc.sql("SELECT event_type FROM outbox_event WHERE message_key = ? ORDER BY seq")
                .param(id(shipment).toString()).query(String.class).list();
        assertThat(types).containsSubsequence(INSPECTED, COMPLETED);
        JsonNode data = outbox(shipment, COMPLETED).getFirst().get("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("shipmentId", "shipmentNumber", "sellerId",
                "warehouseId", "lines", "completedAt");
        assertThat(data.at("/lines/0")).isEqualTo(json.readTree("{\"productId\":\"" + mug
                + "\",\"sku\":\"MUG\",\"expectedQuantity\":4,\"receivedQuantity\":4,\"acceptedQuantity\":0,"
                + "\"rejectedQuantity\":4,\"putAwayQuantity\":0}"));
    }

    // ---- validation

    @Test
    void uc009_ac8_e7_br1_theQuantitiesMustAddUp() throws Exception {
        JsonNode shipment = received(10, 2);
        rejected(shipment, body(shipment, null, line(shipment, 0, 10, 0), line(shipment, 1, 1, 0)),
                "INSPECTION_QUANTITY_MISMATCH", "lines[1].acceptedQuantity");
        rejected(shipment, body(shipment, null, line(shipment, 0, 11, 0), line(shipment, 1, 2, 0)),
                "INSPECTION_QUANTITY_MISMATCH", "lines[0].acceptedQuantity");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void uc009_ac9_e9_br2_otherNeedsANote(String note) throws Exception {
        JsonNode shipment = received(2, 0);
        rejected(shipment, body(shipment, quarantine,
                line(shipment, 0, 1, 1, rejections(rejection("OTHER", 1, note)), null, null),
                line(shipment, 1, 0, 0)), "REJECTION_NOTE_REQUIRED", "lines[0].rejections[0].note");
    }

    @Test
    void uc009_e8_theReasonsMustMatchTheRejectedQuantity() throws Exception {
        JsonNode shipment = received(5, 0);
        String none = line(shipment, 1, 0, 0);
        for (String reasons : List.of(rejections(), rejections(rejection("DAMAGED", 1, null)),
                rejections(rejection("DAMAGED", 3, null)))) {
            rejected(shipment, body(shipment, quarantine, line(shipment, 0, 3, 2, reasons, null, null), none),
                    "VALIDATION_FAILED", "lines[0].rejections");
        }
        rejected(shipment, body(shipment, quarantine, line(shipment, 0, 3, 2,
                        rejections(rejection("DAMAGED", 1, null), rejection("DAMAGED", 1, null)), null, null), none),
                "VALIDATION_FAILED", "lines[0].rejections[1].reasonCode");
        rejected(shipment, body(shipment, quarantine,
                        line(shipment, 0, 3, 2, rejections(rejection("BROKEN", 2, null)), null, null), none),
                "VALIDATION_FAILED", "lines[0].rejections[0].reasonCode");
        rejected(shipment, body(shipment, quarantine,
                        line(shipment, 0, 3, 2, rejections(rejection("DAMAGED", 2, "x".repeat(1001))), null, null),
                        none), "VALIDATION_FAILED", "lines[0].rejections[0].note");
    }

    @Test
    void uc009_ac5_ac6_e13_theUnitsMustMatchTheLine() throws Exception {
        JsonNode shipment = received(1, 3);
        String accepted = unit("ACCEPTED", null, null);
        String damaged = unit("REJECTED", null, "DAMAGED");
        String two = rejections(rejection("DAMAGED", 1, null), rejection("EXPIRED", 1, null));

        unitsRejected(shipment, 3, 0, rejections(), units(accepted, accepted, accepted, accepted), "units");
        unitsRejected(shipment, 3, 0, rejections(), "[]", "units");
        unitsRejected(shipment, 1, 2, two, units(accepted, accepted, damaged), "units");
        unitsRejected(shipment, 2, 1, rejections(rejection("DAMAGED", 1, null)),
                units(unit("ACCEPTED", null, "DAMAGED"), accepted, damaged), "units[0].reasonCode");
        unitsRejected(shipment, 2, 1, rejections(rejection("DAMAGED", 1, null)),
                units(accepted, accepted, unit("REJECTED", null, "EXPIRED")), "units[2].reasonCode");
        unitsRejected(shipment, 1, 2, two, units(accepted, damaged, damaged), "units[2].reasonCode");
        unitsRejected(shipment, 3, 0, rejections(),
                units(unit("ACCEPTED", "S1", null), accepted, unit("ACCEPTED", "S1", null)),
                "units[2].manufacturerSerial");
        unitsRejected(shipment, 3, 0, rejections(), units(accepted, accepted, unit("ACCEPTED", "x".repeat(101), null)),
                "units[2].manufacturerSerial");
        // units on a QUANTITY line
        rejected(shipment, body(shipment, null, line(shipment, 0, 1, 0, rejections(), null, units(accepted)),
                line(shipment, 1, 3, 0)), "VALIDATION_FAILED", "lines[0].units");
    }

    @Test
    void uc009_e14_everyLineExactlyOnce() throws Exception {
        JsonNode shipment = received(1, 1);
        String mugLine = line(shipment, 0, 1, 0);
        String unknown = mugLine.replace(lineId(shipment, 0), UUID.randomUUID().toString());
        rejected(shipment, body(shipment, null, mugLine), "VALIDATION_FAILED", "lines");
        rejected(shipment, body(shipment, null, mugLine, mugLine), "VALIDATION_FAILED", "lines[1].lineId");
        rejected(shipment, body(shipment, null, mugLine, line(shipment, 1, 1, 0), unknown), "VALIDATION_FAILED",
                "lines[2].lineId");
        rejected(shipment, "{\"lines\":[]}", "VALIDATION_FAILED", "version");
        rejected(shipment, body(shipment, null, mugLine.replace("\"acceptedQuantity\":1", "\"acceptedQuantity\":-1"),
                line(shipment, 1, 1, 0)), "VALIDATION_FAILED", "lines[0].acceptedQuantity");
    }

    @Test
    void uc009_ac10_e10_br3_rejectedItemsNeedAQuarantineLocationOfTheWarehouse() throws Exception {
        JsonNode shipment = received(2, 0);
        for (UUID location : Arrays.asList(null, UUID.randomUUID(), location(warehouse, "STORAGE", true),
                location(warehouse, "QUARANTINE", false), location(UUID.randomUUID(), "QUARANTINE", true))) {
            rejected(shipment, body(shipment, location,
                    line(shipment, 0, 1, 1, rejections(rejection("DAMAGED", 1, null)), null, null),
                    line(shipment, 1, 0, 0)), "INVALID_LOCATION", "quarantineLocationId");
        }
    }

    // ---- photos

    @Test
    void uc009_ac11_e11_br4_aForeignOrUnknownPhotoIsRefused() throws Exception {
        JsonNode shipment = received(1, 1);
        UUID own = attachment();
        UUID foreign = UUID.randomUUID();
        rejected(shipment, body(shipment, null, line(shipment, 0, 1, 0),
                        line(shipment, 1, 1, 0, rejections(), "[\"" + own + "\",\"" + foreign + "\"]", null)),
                "INVALID_ATTACHMENT", "lines[1].attachmentIds[1]");
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = "NORMAL", mode = EnumSource.Mode.EXCLUDE)
    void uc009_ac11_e12_withoutAClearAnswerNothingIsStoredAndTheKeyStaysUsable(Mode broken) throws Exception {
        JsonNode shipment = received(1, 1);
        String body = body(shipment, null,
                line(shipment, 0, 1, 0, rejections(), "[\"" + attachment() + "\"]", null), line(shipment, 1, 1, 0));
        String key = UUID.randomUUID().toString();

        mode = broken;
        inspect(worker, shipment, body, key).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
        assertStillReceived(shipment);

        mode = Mode.NORMAL;
        inspect(worker, shipment, body, key).andExpect(status().isOk());
    }

    @Test
    void uc009_ac12_withoutPhotosAttachmentServiceIsNotNeeded() throws Exception {
        mode = Mode.DOWN;
        JsonNode shipment = received(1, 1);
        inspect(worker, shipment, body(shipment, null, line(shipment, 0, 1, 0), line(shipment, 1, 1, 0)))
                .andExpect(status().isOk());
        assertThat(CALLS).isEmpty();
    }

    @Test
    void uc009_ac13_e15_br4_atMostTenPhotosPerLineAndNoneTwice() throws Exception {
        JsonNode shipment = received(1, 1);
        UUID photo = attachment();
        rejected(shipment, body(shipment, null, line(shipment, 0, 1, 0, rejections(), ids(randomIds(11)), null),
                line(shipment, 1, 1, 0)), "VALIDATION_FAILED", "lines[0].attachmentIds");
        rejected(shipment, body(shipment, null,
                line(shipment, 0, 1, 0, rejections(), ids(List.of(photo, photo)), null), line(shipment, 1, 1, 0)),
                "VALIDATION_FAILED", "lines[0].attachmentIds");
        assertThat(CALLS).isEmpty();
    }

    // TL-12 and BR-4: one call of at most 100 IDs, so a request cannot name more different photos
    @Test
    void uc009_br4_atMostAHundredDifferentPhotosPerRequest() throws Exception {
        List<UUID> products = IntStream.range(0, 11)
                .mapToObj(i -> product(sellerId, "P" + i, "QUANTITY", true)).toList();
        JsonNode shipment = receive(submit(products.stream().map(p -> line(p, 1)).collect(Collectors.joining(","))),
                products.stream().map(p -> 1).toList());
        List<UUID> photos = randomIds(101);
        KNOWN.addAll(photos);
        Function<Integer, String> tooMany = n -> body(shipment, null, IntStream.range(0, 11)
                .mapToObj(i -> line(shipment, i, 1, 0, rejections(),
                        ids(photos.subList(Math.min(i * 10, n), Math.min(i * 10 + 10, n))), null))
                .toArray(String[]::new));

        rejected(shipment, tooMany.apply(101), "VALIDATION_FAILED", "lines");
        assertThat(CALLS).isEmpty();
        inspect(worker, shipment, tooMany.apply(100)).andExpect(status().isOk());
        assertThat(CALLS).hasSize(1);
    }

    // ---- state, credentials, transaction

    @Test
    void uc009_ac16_e4_e5_br1_onlyAReceivedShipmentInItsCurrentVersion() throws Exception {
        JsonNode shipment = received(1, 1);
        String good = body(shipment, null, line(shipment, 0, 1, 0), line(shipment, 1, 1, 0));
        inspect(worker, shipment, good.replace("\"version\":2", "\"version\":1")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        assertStillReceived(shipment);

        inspect(worker, shipment, good).andExpect(status().isOk());
        inspect(worker, shipment, good.replace("\"version\":2", "\"version\":3")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        JsonNode submitted = submit(line(mug, 1) + "," + line(phone, 1));
        inspect(worker, submitted, body(submitted, null, line(submitted, 0, 1, 0), line(submitted, 1, 1, 0)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        assertThat(outbox(shipment, INSPECTED)).hasSize(1);
    }

    @Test
    void uc009_ac17_e3_draftsUnknownAndForeignShipmentsAreNotFound() throws Exception {
        JsonNode shipment = received(1, 1);
        String good = body(shipment, null, line(shipment, 0, 1, 0), line(shipment, 1, 1, 0));
        JsonNode draft = draft();
        for (ResultActions result : List.of(
                inspect(worker, draft, good),
                inspect(staffToken("WAREHOUSE_WORKER", UUID.randomUUID()), shipment, good),
                inspect(staffToken("WAREHOUSE_MANAGER"), shipment, good),
                send(post(OPS + "/" + UUID.randomUUID() + "/inspect")
                        .header(IdempotencyService.HEADER, UUID.randomUUID().toString()), worker, good))) {
            result.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        assertStillReceived(shipment);
    }

    @Test
    void uc009_ac17_ac18_e1_e2_e6_credentialsRolesAndKey() throws Exception {
        JsonNode shipment = received(1, 1);
        String good = body(shipment, null, line(shipment, 0, 1, 0), line(shipment, 1, 1, 0));
        for (String token : List.of(seller, admin)) {
            inspect(token, shipment, good).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        mvc.perform(post(OPS + "/" + id(shipment) + "/inspect")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        send(post(OPS + "/" + id(shipment) + "/inspect"), worker, good).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
        assertStillReceived(shipment);
    }

    @Test
    void uc009_ac15_withoutTheAuditEntryNothingIsInspected() throws Exception {
        JsonNode shipment = received(1, 1);
        String body = body(shipment, null, line(shipment, 0, 1, 0), line(shipment, 1, 1, 0));
        executeAsOwner("""
                CREATE FUNCTION refuse_audit() RETURNS trigger LANGUAGE plpgsql AS
                    $$ BEGIN RAISE EXCEPTION 'no audit'; END $$;
                CREATE TRIGGER refuse_audit BEFORE INSERT ON outbox_event FOR EACH ROW
                    WHEN (NEW.topic = 'audit.events') EXECUTE FUNCTION refuse_audit();
                """);
        try {
            inspect(worker, shipment, body).andExpect(status().isInternalServerError());
        } finally {
            executeAsOwner("DROP TRIGGER refuse_audit ON outbox_event; DROP FUNCTION refuse_audit()");
        }
        assertStillReceived(shipment);
    }

    @Test
    void uc009_br5_br11_ofTwoInspectionsAtTheSameTimeOneWins() throws Exception {
        JsonNode shipment = received(1, 50);
        String body = body(shipment, null, line(shipment, 0, 1, 0), line(shipment, 1, 50, 0));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> inspect(worker, shipment, body).andReturn().getResponse().getStatus());
            var second = pool.submit(() -> inspect(manager, shipment, body).andReturn().getResponse().getStatus());
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(count("inbound_unit")).isEqualTo(50);
        assertThat(outbox(shipment, INSPECTED)).hasSize(1);
    }

    // ---- helpers

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/internal/v1/attachment-validations", InspectShipmentIntegrationTest::answer);
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void answer(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        CALLS.add(new Call(exchange.getRequestHeaders().getFirst("Authorization"), body));
        var requested = java.util.regex.Pattern.compile("[0-9a-f-]{36}")
                .matcher(body.substring(body.indexOf("attachmentIds")));
        List<String> results = new ArrayList<>();
        while (requested.find()) {
            UUID id = UUID.fromString(requested.group());
            results.add("{\"attachmentId\":\"" + id + "\",\"valid\":" + KNOWN.contains(id) + "}");
        }
        if (mode == Mode.MISSING_ENTRY) {
            results.clear();
        }
        String response = mode == Mode.NOT_JSON ? "<html/>" : "[" + String.join(",", results) + "]";
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(mode == Mode.DOWN ? 500 : 200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static UUID attachment() {
        UUID id = UUID.randomUUID();
        KNOWN.add(id);
        return id;
    }

    private UUID location(UUID warehouseId, String type, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO location_summary (location_id, warehouse_id, code, type, active, source_version)
                VALUES (?, ?, 'LOC', ?, ?, 1)
                """).params(id, warehouseId, type, active).update();
        return id;
    }

    /** Mugs (QUANTITY) on line 0 and phones (SERIALIZED) on line 1, version 2. A received 0 is announced as 1. */
    private JsonNode received(int mugs, int phones) throws Exception {
        return receive(submit(line(mug, Math.max(mugs, 1)) + "," + line(phone, Math.max(phones, 1))),
                List.of(mugs, phones));
    }

    private JsonNode submit(String lines) throws Exception {
        JsonNode draft = read(create(seller, body(lines, "{}", today())).andExpect(status().isCreated()));
        return read(send(post(PATH + "/" + id(draft) + "/submit"), seller,
                "{\"version\":" + draft.get("version").asLong() + "}").andExpect(status().isOk()));
    }

    private JsonNode receive(JsonNode shipment, List<Integer> quantities) throws Exception {
        String lines = IntStream.range(0, quantities.size())
                .mapToObj(i -> "{\"lineId\":\"" + lineId(shipment, i) + "\",\"receivedQuantity\":"
                        + quantities.get(i) + "}")
                .collect(Collectors.joining(","));
        return read(send(post(OPS + "/" + id(shipment) + "/receive")
                        .header(IdempotencyService.HEADER, UUID.randomUUID().toString()), manager,
                "{\"version\":1,\"packagesReceivedCount\":1,\"lines\":[" + lines + "]}").andExpect(status().isOk()));
    }

    private ResultActions inspect(String token, JsonNode shipment, String body) throws Exception {
        return inspect(token, shipment, body, UUID.randomUUID().toString());
    }

    private ResultActions inspect(String token, JsonNode shipment, String body, String key) throws Exception {
        return send(post(OPS + "/" + id(shipment) + "/inspect").header(IdempotencyService.HEADER, key), token, body);
    }

    private void rejected(JsonNode shipment, String body, String code, String field) throws Exception {
        inspect(worker, shipment, body).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value(code)).andExpect(jsonPath("$.errors[0].field").value(field));
        assertStillReceived(shipment);
    }

    private void unitsRejected(JsonNode shipment, int accepted, int rejected, String rejections, String units,
                               String field) throws Exception {
        rejected(shipment, body(shipment, quarantine, line(shipment, 0, 1, 0),
                line(shipment, 1, accepted, rejected, rejections, null, units)), "VALIDATION_FAILED",
                "lines[1]." + field);
    }

    private void assertStillReceived(JsonNode shipment) throws Exception {
        send(get(OPS + "/" + id(shipment)), manager, null).andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.lines[0].acceptedQuantity").doesNotExist())
                .andExpect(jsonPath("$.lines[0].rejections").isEmpty())
                .andExpect(jsonPath("$.lines[0].attachmentIds").isEmpty());
        assertThat(count("inbound_unit")).isZero();
        assertThat(outbox(shipment, INSPECTED)).isEmpty();
        assertThat(audit(shipment)).isEmpty();
    }

    private static String body(JsonNode shipment, UUID location, String... lines) {
        return "{\"version\":2," + (location == null ? "" : "\"quarantineLocationId\":\"" + location + "\",")
                + "\"lines\":[" + String.join(",", lines) + "]}";
    }

    private static String line(JsonNode shipment, int index, int accepted, int rejected) {
        return line(shipment, index, accepted, rejected, rejections(), null, null);
    }

    private static String line(JsonNode shipment, int index, int accepted, int rejected, String rejections,
                               String attachmentIds, String units) {
        return "{\"lineId\":\"" + lineId(shipment, index) + "\",\"acceptedQuantity\":" + accepted
                + ",\"rejectedQuantity\":" + rejected + ",\"rejections\":" + rejections
                + (attachmentIds == null ? "" : ",\"attachmentIds\":" + attachmentIds)
                + (units == null ? "" : ",\"units\":" + units) + "}";
    }

    private static String rejections(String... rejections) {
        return "[" + String.join(",", rejections) + "]";
    }

    private static String rejection(String code, int quantity, String note) {
        return "{\"reasonCode\":\"" + code + "\",\"quantity\":" + quantity
                + (note == null ? "" : ",\"note\":\"" + note + "\"") + "}";
    }

    private static String units(String... units) {
        return "[" + String.join(",", units) + "]";
    }

    private static String unit(String outcome, String serial, String reason) {
        return "{\"outcome\":\"" + outcome + "\"" + (serial == null ? "" : ",\"manufacturerSerial\":\"" + serial + "\"")
                + (reason == null ? "" : ",\"reasonCode\":\"" + reason + "\"") + "}";
    }

    private static List<UUID> randomIds(int count) {
        return IntStream.range(0, count).mapToObj(i -> UUID.randomUUID()).toList();
    }

    private static String ids(List<UUID> ids) {
        return ids.stream().map(i -> "\"" + i + "\"").collect(Collectors.joining(",", "[", "]"));
    }

    private static String lineId(JsonNode shipment, int index) {
        return shipment.at("/lines/" + index + "/id").asString();
    }

    private static List<String> values(JsonNode array, String field) {
        return array.valueStream().map(n -> n.get(field).asString()).toList();
    }

    private String staffToken(String role, UUID... warehouses) {
        return "Bearer " + TestTokens.token(staffId.toString(), List.of(role), null,
                Arrays.stream(warehouses).map(UUID::toString).toList());
    }

    private List<JsonNode> outbox(JsonNode shipment, String type) {
        return jdbc.sql("SELECT payload FROM outbox_event WHERE message_key = ? AND event_type = ?")
                .params(id(shipment).toString(), type).query(String.class).list().stream().map(json::readTree).toList();
    }

    private List<JsonNode> audit(JsonNode shipment) {
        return outbox(shipment, "audit.AuditRecorded.v1").stream().map(e -> e.get("data"))
                .filter(d -> d.get("action").asString().equals("INSPECTION_COMPLETED")).toList();
    }
}
