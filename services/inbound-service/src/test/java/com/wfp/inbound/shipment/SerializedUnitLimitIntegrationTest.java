package com.wfp.inbound.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inbound.common.idempotency.IdempotencyService;
import com.wfp.inbound.support.KafkaTestSupport;
import com.wfp.inbound.support.TestTokens;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;
import tools.jackson.databind.JsonNode;

/**
 * TL-12: at most 5,000 serialized units per shipment and 5,000 items per put-away request, and the largest events these
 * limits allow reach a real broker through the relay.
 */
class SerializedUnitLimitIntegrationTest extends ShipmentTestBase {

    private static final String OPS = "/api/v1/ops/inbound-shipments";
    private static final String TOPIC = "inbound.inbound-shipment.events";
    private static final int MESSAGE_LIMIT = 10_485_760;
    /** A control character is 6 bytes in JSON, the most one character of a serial or note can take. */
    private static final String CONTROL = "\\u0001";
    private static final String OTHER_CONTROL = "\\u0002";
    private static final String[] REASONS =
            {"DAMAGED", "DEFECTIVE", "WRONG_ITEM", "EXPIRED", "MISSING_PARTS", "NOT_LABELED", "OTHER"};

    private String worker;

    @BeforeEach
    void staff() {
        worker = "Bearer " + TestTokens.token(UUID.randomUUID().toString(), List.of("WAREHOUSE_WORKER"), null,
                List.of(warehouse.toString()));
    }

    @Test
    void createEditAndSubmitRefuseMoreThan5000SerializedUnitsOverAllLines() throws Exception {
        List<UUID> products = products(3, "SERIALIZED");
        create(seller, body(lines(products, 2000, 2000, 1001), "", today())).andExpect(tooManyUnits());

        // lines of QUANTITY products do not count
        JsonNode draft = read(create(seller, body(lines(products, 2000, 2000, 1000) + "," + line(mug, 100_000),
                "{\"carrier\":\"DHL\"}", today())).andExpect(status().isCreated()));
        update(draft, lines(products, 2000, 2000, 1001), "{\"carrier\":\"DHL\"}", today()).andExpect(tooManyUnits());

        // a draft that was saved above the limit
        jdbc.sql("UPDATE inbound_shipment_line SET expected_quantity = 2000 WHERE shipment_id = ? "
                + "AND tracking_mode = 'SERIALIZED'").param(id(draft)).update();
        submit(draft).andExpect(tooManyUnits());
    }

    @Test
    void receiveRefusesMoreThan5000SerializedUnitsInTotal() throws Exception {
        JsonNode shipment = submitted(products(3, "SERIALIZED"), 2000, 2000, 1000);

        receive(shipment, 2000, 2000, 1001).andExpect(tooManyUnits());

        receive(shipment, 2000, 2000, 1000).andExpect(status().isOk());
    }

    @Test
    void aShipmentReceivedAboveTheLimitCanStillBeInspectedAndPutAway() throws Exception {
        // received as QUANTITY lines and then turned into what an earlier version accepted
        JsonNode shipment = submitted(products(3, "QUANTITY"), 2000, 2000, 2000);
        receive(shipment, 2000, 2000, 2000).andExpect(status().isOk());
        jdbc.sql("UPDATE inbound_shipment_line SET tracking_mode = 'SERIALIZED' WHERE shipment_id = ?")
                .param(id(shipment)).update();

        JsonNode inspected = read(inspect(shipment, i -> accepted(shipment, i, 2000, false)).andExpect(status().isOk()));
        UUID shelf = location("STORAGE");
        List<String> items = new ArrayList<>();
        inspected.get("lines").forEach(l -> items.add("{\"lineId\":\"" + l.get("id").asString()
                + "\",\"locationId\":\"" + shelf + "\",\"unitBarcodes\":[" + l.get("units").valueStream()
                .map(u -> "\"" + u.get("barcode").asString() + "\"").collect(Collectors.joining(",")) + "]}"));

        putAway(shipment, items).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test
    void theLargestInspectionEventReachesTheBroker() throws Exception {
        JsonNode shipment = received(100, 50);
        String note = CONTROL.repeat(1000);
        UUID quarantine = location("QUARANTINE");

        // every unit rejected, with 7 reasons and the longest note on each of the 100 lines
        inspect(shipment, i -> {
            List<String> rejections = new ArrayList<>();
            List<String> units = new ArrayList<>();
            for (int r = 0; r < REASONS.length; r++) {
                int quantity = r == 0 ? 8 : 7;
                rejections.add("{\"reasonCode\":\"" + REASONS[r] + "\",\"quantity\":" + quantity + ",\"note\":\""
                        + note + "\"}");
                String reason = REASONS[r];
                IntStream.range(0, quantity).forEach(u -> units.add("{\"outcome\":\"REJECTED\",\"manufacturerSerial\":\""
                        + serial(units.size()) + "\",\"reasonCode\":\"" + reason + "\"}"));
            }
            return "{\"lineId\":\"" + lineId(shipment, i) + "\",\"acceptedQuantity\":0,\"rejectedQuantity\":50,"
                    + "\"rejections\":[" + String.join(",", rejections) + "],\"units\":[" + String.join(",", units)
                    + "]}";
        }, quarantine).andExpect(status().isOk());

        assertThat(published(shipment, "inbound.InboundShipmentInspected.v1"))
                .isBetween(7_500_000, MESSAGE_LIMIT);
    }

    @Test
    void theLargestPutAwayEventReachesTheBrokerAndOneMoreItemIsRefused() throws Exception {
        JsonNode shipment = received(100, 50);
        JsonNode inspected = read(inspect(shipment, i -> accepted(shipment, i, 50, true)).andExpect(status().isOk()));
        List<UUID> shelves = IntStream.range(0, 50).mapToObj(i -> location("STORAGE")).toList();
        List<String> items = new ArrayList<>();
        inspected.get("lines").forEach(l -> {
            for (int u = 0; u < 50; u++) {
                items.add("{\"lineId\":\"" + l.get("id").asString() + "\",\"locationId\":\"" + shelves.get(u)
                        + "\",\"unitBarcodes\":[\"" + l.get("units").get(u).get("barcode").asString() + "\"]}");
            }
        });
        assertThat(items).hasSize(5000);

        List<String> oneMore = new ArrayList<>(items);
        oneMore.add(items.getFirst());
        putAway(shipment, oneMore).andExpect(field("items"));
        putAway(shipment, items).andExpect(status().isOk());

        assertThat(published(shipment, "inbound.InboundPutAwayRecorded.v1")).isBetween(4_000_000, MESSAGE_LIMIT);
    }

    /** The size in bytes of the event as it arrives at the broker. */
    private int published(JsonNode shipment, String type) {
        try (var consumer = KafkaTestSupport.consumer(kafkaBootstrapServers(), TOPIC)) {
            long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            while (System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (record.key().equals(id(shipment).toString()) && record.value().contains(type)) {
                        return record.value().getBytes(StandardCharsets.UTF_8).length;
                    }
                }
            }
        }
        throw new AssertionError(type + " did not arrive; outbox: " + jdbc
                .sql("SELECT last_error FROM outbox_event WHERE message_key = ? AND event_type = ?")
                .params(id(shipment).toString(), type).query(String.class).list());
    }

    private JsonNode received(int lineCount, int unitsPerLine) throws Exception {
        int[] quantities = IntStream.range(0, lineCount).map(i -> unitsPerLine).toArray();
        JsonNode shipment = submitted(products(lineCount, "SERIALIZED"), quantities);
        receive(shipment, quantities).andExpect(status().isOk());
        return shipment;
    }

    private JsonNode submitted(List<UUID> products, int... quantities) throws Exception {
        JsonNode draft = read(create(seller, body(lines(products, quantities), "{\"carrier\":\"DHL\"}", today()))
                .andExpect(status().isCreated()));
        return read(submit(draft).andExpect(status().isOk()));
    }

    private ResultActions submit(JsonNode draft) throws Exception {
        return send(post(PATH + "/" + id(draft) + "/submit"), seller,
                "{\"version\":" + draft.get("version").asLong() + "}");
    }

    private ResultActions receive(JsonNode shipment, int... quantities) throws Exception {
        String lines = IntStream.range(0, quantities.length)
                .mapToObj(i -> "{\"lineId\":\"" + lineId(shipment, i) + "\",\"receivedQuantity\":" + quantities[i] + "}")
                .collect(Collectors.joining(","));
        return staffAction(shipment, "receive", "{\"version\":" + shipment.get("version").asLong()
                + ",\"packagesReceivedCount\":1,\"lines\":[" + lines + "]}");
    }

    private ResultActions inspect(JsonNode submitted, IntFunction<String> line) throws Exception {
        return inspect(submitted, line, null);
    }

    private ResultActions inspect(JsonNode submitted, IntFunction<String> line, UUID quarantine) throws Exception {
        String lines = IntStream.range(0, submitted.get("lines").size()).mapToObj(line)
                .collect(Collectors.joining(","));
        return staffAction(submitted, "inspect", "{\"version\":" + (submitted.get("version").asLong() + 1)
                + (quarantine == null ? "" : ",\"quarantineLocationId\":\"" + quarantine + "\"")
                + ",\"lines\":[" + lines + "]}");
    }

    /** With serials, every unit is listed; without, the service generates them. */
    private static String accepted(JsonNode shipment, int index, int quantity, boolean withSerials) {
        String units = !withSerials ? "" : ",\"units\":[" + IntStream.range(0, quantity)
                .mapToObj(i -> "{\"outcome\":\"ACCEPTED\",\"manufacturerSerial\":\"" + serial(i) + "\"}")
                .collect(Collectors.joining(",")) + "]";
        return "{\"lineId\":\"" + lineId(shipment, index) + "\",\"acceptedQuantity\":" + quantity
                + ",\"rejectedQuantity\":0" + units + "}";
    }

    private ResultActions putAway(JsonNode shipment, List<String> items) throws Exception {
        return staffAction(shipment, "put-aways", "{\"items\":[" + String.join(",", items) + "]}");
    }

    private ResultActions staffAction(JsonNode shipment, String action, String body) throws Exception {
        return send(post(OPS + "/" + id(shipment) + "/" + action)
                .header(IdempotencyService.HEADER, UUID.randomUUID().toString()), worker, body);
    }

    /** 100 control characters, different for every number: a serial is unique on its line. */
    private static String serial(int number) {
        return IntStream.range(0, 100).mapToObj(bit -> bit < 16 && (number >> bit & 1) == 1 ? OTHER_CONTROL : CONTROL)
                .collect(Collectors.joining());
    }

    private static String lineId(JsonNode shipment, int index) {
        return shipment.get("lines").get(index).get("id").asString();
    }

    private List<UUID> products(int count, String mode) {
        return IntStream.range(0, count)
                .mapToObj(i -> product(sellerId, "SKU-" + UUID.randomUUID(), mode, true)).toList();
    }

    private static String lines(List<UUID> products, int... quantities) {
        return IntStream.range(0, quantities.length).mapToObj(i -> line(products.get(i), quantities[i]))
                .collect(Collectors.joining(","));
    }

    private UUID location(String type) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO location_summary (location_id, warehouse_id, code, type, active, source_version) "
                + "VALUES (?, ?, ?, ?, true, 1)").params(id, warehouse, "L-" + id, type).update();
        return id;
    }

    private static ResultMatcher tooManyUnits() {
        return result -> {
            field("lines").match(result);
            jsonPath("$.errors[0].code").value("TOO_MANY_UNITS").match(result);
        };
    }
}
