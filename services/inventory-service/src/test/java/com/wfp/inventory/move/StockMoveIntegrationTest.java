package com.wfp.inventory.move;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wfp.inventory.support.StaffViewTestBase;
import com.wfp.inventory.support.TestTokens;
import java.net.URI;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/** UC-INVENTORY-021: moving stock between locations. */
@ExtendWith(OutputCaptureExtension.class)
class StockMoveIntegrationTest extends StaffViewTestBase {

    private static final String MOVES = "/api/v1/stock-moves";

    @Autowired DataSource dataSource;
    @Autowired KafkaTemplate<Object, Object> kafka;

    private final UUID worker = UUID.randomUUID();
    private final ExecutorService threads = Executors.newFixedThreadPool(2);
    private UUID from;
    private UUID to;
    private UUID product;

    @BeforeEach
    void aProduct() {
        from = location(warehouseA, "A-01");
        to = location(warehouseA, "B-02");
        product = product("MUG");
    }

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    /** Criteria 1 and 7, BR-1: only the two stock items change; record, ledger and audit entry, no business event. */
    @Test
    void unreservedStockMovesAndTheTotalsStay() throws Exception {
        UUID source = stock(product, from, 10, 3);
        UUID target = stock(product, to, 2, 0);
        // below the threshold, but not yet noticed: a move must not evaluate it
        threshold(product, seller, 100, "OK");

        var response = send(quantity(from, to, 4, ",\"note\":\"Clear the shelf\""));

        JsonNode created = created(response);
        UUID id = UUID.fromString(created.path("moveId").asString());
        assertThat(response.getHeader("Location")).isEqualTo(MOVES + "/" + id);
        assertThat(created.path("fromLocationCode").asString()).isEqualTo("A-01");
        assertThat(created.path("toLocationCode").asString()).isEqualTo("B-02");
        assertThat(created.path("quantity").asInt()).isEqualTo(4);
        assertThat(created.path("note").asString()).isEqualTo("Clear the shelf");
        assertThat(created.path("units").size()).isZero();
        assertThat(counters(source)).isEqualTo("6:3:3");
        assertThat(counters(target)).isEqualTo("6:0:6");
        assertThat(totals(product)).isEqualTo("12:3:9");
        assertThat(jdbc.sql("SELECT * FROM stock_move WHERE id = ?").param(id).query().singleRow())
                .containsEntry("seller_id", seller).containsEntry("sku", "MUG")
                .containsEntry("warehouse_id", warehouseA).containsEntry("from_stock_item_id", source)
                .containsEntry("to_stock_item_id", target).containsEntry("quantity", 4)
                .containsEntry("created_by", worker);
        assertThat(jdbc.sql("""
                        SELECT movement_type || ' ' || location_id || ' ' || stock_item_id || ' ' || on_hand_delta
                        FROM stock_movement WHERE source_type = 'STOCK_MOVE' AND source_id = ?
                        ORDER BY on_hand_delta""").param(id).query(String.class).list())
                .containsExactly("MOVE_OUT " + from + " " + source + " -4", "MOVE_IN " + to + " " + target + " 4");

        // the one event of the move is the audit entry: no StockAdjusted, no LowStock*
        assertThat(eventsAbout(product, id)).containsExactly("audit.events");
        JsonNode audit = audit(id);
        assertThat(audit.path("action").asString()).isEqualTo("STOCK_MOVED");
        assertThat(audit.path("actorId").asString()).isEqualTo(worker.toString());
        assertThat(audit.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(audit.path("warehouseId").asString()).isEqualTo(warehouseA.toString());
        assertThat(audit.path("resourceType").asString()).isEqualTo("STOCK_MOVE");
        JsonNode details = audit.path("details");
        assertThat(details.propertyNames())
                .containsExactlyInAnyOrder("sku", "fromLocationCode", "toLocationCode", "quantity");
        assertThat(details.path("fromLocationCode").asString()).isEqualTo("A-01");
        assertThat(details.path("toLocationCode").asString()).isEqualTo("B-02");
    }

    /** Criterion 2, E5, E6, A5: reserved and missing stock stays; the whole available quantity can go. */
    @Test
    void reservedStockStays() throws Exception {
        UUID source = stock(product, from, 10, 3);

        problem(send(quantity(from, to, 8)), 422, "RESERVED_STOCK_PROTECTED");
        problem(send(quantity(from, to, 10)), 422, "RESERVED_STOCK_PROTECTED");
        problem(send(quantity(from, to, 11)), 422, "NEGATIVE_STOCK_NOT_ALLOWED");
        // a location that never held the product
        problem(send(quantity(to, from, 1)), 422, "NEGATIVE_STOCK_NOT_ALLOWED");
        assertThat(counters(source)).isEqualTo("10:3:7");
        assertNothingMoved(product);
        assertThat(stockItems(product)).isEqualTo(1);

        created(send(quantity(from, to, 7)));

        assertThat(counters(source)).isEqualTo("3:3:0");
        assertThat(totals(product)).isEqualTo("10:3:7");
    }

    /** Criterion 3, A1: units change their location only; the seller's history does not tell. */
    @Test
    void availableUnitsMove() throws Exception {
        UUID phone = serialized();
        UUID source = stock(phone, from, 3, 0);
        UUID first = unit(phone, from, "IU5500000001", "AVAILABLE");
        UUID second = unit(phone, from, "IU5500000002", "AVAILABLE");
        unit(phone, from, "IU5500000003", "AVAILABLE");
        String sellerSummary = body(sellerToken(), "/api/v1/stock-summaries/{id}", phone).toString();

        JsonNode created = created(send(units(phone, from, to, " IU5500000001 ", "IU5500000002")));

        UUID id = UUID.fromString(created.path("moveId").asString());
        assertThat(created.path("quantity").asInt()).isEqualTo(2);
        assertThat(created.path("units").valueStream().map(u -> u.path("barcode").asString()))
                .containsExactly("IU5500000001", "IU5500000002");
        assertThat(counters(source)).isEqualTo("1:0:1");
        assertThat(jdbc.sql("""
                        SELECT tracking_mode || ':' || on_hand || ':' || created_by FROM stock_item
                        WHERE location_id = ?""").param(to).query(String.class).single())
                .isEqualTo("SERIALIZED:2:" + worker);
        assertThat(totals(phone)).isEqualTo("3:0:3");
        for (UUID unit : List.of(first, second)) {
            assertThat(jdbc.sql("SELECT * FROM inventory_unit WHERE id = ?").param(unit).query().singleRow())
                    .containsEntry("status", "AVAILABLE").containsEntry("location_id", to)
                    .containsEntry("updated_by", worker);
            assertThat(jdbc.sql("SELECT * FROM inventory_unit_history WHERE unit_id = ?").param(unit).query()
                    .singleRow())
                    .containsEntry("from_status", "AVAILABLE").containsEntry("to_status", "AVAILABLE")
                    .containsEntry("cause", "MOVE").containsEntry("cause_id", id)
                    .containsEntry("location_id", to).containsEntry("created_by", worker);
        }
        assertThat(jdbc.sql("SELECT unit_id FROM stock_move_unit WHERE move_id = ?").param(id).query(UUID.class)
                .list()).containsExactlyInAnyOrder(first, second);
        assertThat(audit(id).path("details").path("unitBarcodes").valueStream().map(JsonNode::asString))
                .containsExactly("IU5500000001", "IU5500000002");
        assertThat(body(sellerToken(), "/api/v1/inventory-units/{id}", first).path("history").size()).isZero();
        assertThat(body(sellerToken(), "/api/v1/stock-summaries/{id}", phone).toString()).isEqualTo(sellerSummary);
        assertThat(body(admin(), "/api/v1/ops/inventory-units/{id}", first).path("history").get(0).path("cause")
                .asString()).isEqualTo("MOVE");
    }

    /** Criterion 4, E6, E7: only an available unit of this product at the source moves. */
    @Test
    void onlyAvailableUnitsOfTheSourceMove() throws Exception {
        UUID phone = serialized();
        UUID other = serialized();
        UUID elsewhere = location(warehouseA, "A-03");
        UUID source = stock(phone, from, 2, 1);
        unit(phone, from, "IU5500000011", "AVAILABLE");
        reservedUnit(phone, "IU5500000012");
        unit(phone, elsewhere, "IU5500000013", "AVAILABLE");
        unit(phone, from, "IU5500000014", "LOST");
        unit(phone, null, "IU5500000015", "PICKED");
        unit(other, from, "IU5500000016", "AVAILABLE");

        problem(send(units(phone, from, to, "IU5500000012")), 422, "RESERVED_STOCK_PROTECTED");
        problem(send(units(phone, from, to, "IU5500000011", "IU5500000012")), 422, "RESERVED_STOCK_PROTECTED");
        for (String barcode : List.of("IU5500000013", "IU5500000014", "IU5500000015", "IU5500000016",
                "IU9999999999", "iu5500000011")) {
            JsonNode problem = problem(send(units(phone, from, to, "IU5500000011", barcode)), 422,
                    "UNKNOWN_UNIT_BARCODE");
            assertThat(problem.path("errors").get(0).path("field").asString()).isEqualTo("unitBarcodes[1]");
        }
        assertThat(counters(source)).isEqualTo("2:1:1");
        assertNothingMoved(phone);
    }

    /** Criterion 5, E3, E4: nothing tells why a location cannot be used. */
    @Test
    void theTargetIsAnotherActiveStorageLocationOfTheWarehouse() throws Exception {
        stock(product, from, 5, 0);
        UUID quarantine = location("QUARANTINE", "Q-01", true);
        UUID packing = location("PACKING", "P-01", true);
        UUID inactive = location("STORAGE", "A-09", false);
        UUID foreign = location(warehouseB, "B-01");
        // also for a caller who may see both warehouses
        String both = token("WAREHOUSE_MANAGER", warehouseA, warehouseB);

        for (UUID bad : List.of(quarantine, packing, inactive, foreign, UUID.randomUUID())) {
            problem(send(both, key(), quantity(from, bad, 1)), 422, "INVALID_LOCATION");
        }
        problem(send(quantity(UUID.randomUUID(), to, 1)), 422, "INVALID_LOCATION");
        JsonNode same = problem(send(quantity(from, from, 1)), 422, "VALIDATION_FAILED");
        assertThat(same.path("errors").get(0).path("field").asString()).isEqualTo("toLocationId");
        problem(send(body(UUID.randomUUID(), from, to, "\"quantity\":1")), 404, "RESOURCE_NOT_FOUND");
        assertNothingMoved(product);
        assertThat(stockItems(product)).isEqualTo(1);
    }

    /** Criterion 6, A2, A3, A6: misplaced stock can always leave; the source is then empty. */
    @Test
    void stockLeavesAnInactiveOrNonStorageLocation() throws Exception {
        UUID retired = location("STORAGE", "A-10", false);
        UUID packing = location("PACKING", "P-02", true);
        UUID old = product(seller, "OLD", "Old mug", "QUANTITY", false);
        UUID first = stock(old, retired, 5, 0);
        UUID second = stock(old, packing, 1, 0);

        created(send(quantity(old, retired, to, 5)));
        created(send(quantity(old, packing, to, 1)));

        // what the occupancy check of UC-INVENTORY-020 looks at: no stock left at the source
        assertThat(counters(first)).isEqualTo("0:0:0");
        assertThat(counters(second)).isEqualTo("0:0:0");
        assertThat(totals(old)).isEqualTo("6:0:6");
    }

    /** E8, E10 and the validations table. */
    @Test
    void invalidRequestsAreRejected() throws Exception {
        UUID phone = serialized();
        stock(product, from, 5, 0);
        for (String fields : List.of("\"note\":\"n\"", "\"quantity\":0", "\"quantity\":-1", "\"quantity\":100001",
                "\"quantity\":1,\"unitBarcodes\":[\"IU1\"]", "\"quantity\":1,\"unitBarcodes\":[]",
                "\"quantity\":1,\"note\":\"" + "n".repeat(1001) + "\"", "\"quantity\":1,\"note\":\"a\\u0000\"")) {
            problem(send(body(product, from, to, fields)), 422, "VALIDATION_FAILED");
        }
        for (String fields : List.of("\"note\":\"n\"", "\"unitBarcodes\":[]", "\"unitBarcodes\":[\" \"]",
                "\"unitBarcodes\":[null]", "\"unitBarcodes\":[\"IU1\",\" IU1 \"]",
                "\"unitBarcodes\":[\"IU1\"],\"quantity\":1")) {
            problem(send(body(phone, from, to, fields)), 422, "VALIDATION_FAILED");
        }
        problem(send("{\"productId\":\"" + product + "\",\"quantity\":1}"), 422, "VALIDATION_FAILED");
        problem(send("{"), 400, "MALFORMED_REQUEST");
        problem(send(body(product, from, to, "\"quantity\":\"1\"")), 400, "MALFORMED_REQUEST");
        assertNothingMoved(product);
        assertNothingMoved(phone);
    }

    /** The limit of UC-INVENTORY-021: 100 units in one move. */
    @Test
    void aSerializedMoveTakesAtMostOneHundredUnits() throws Exception {
        UUID phone = serialized();
        stock(phone, from, 101, 0);
        String[] barcodes = IntStream.rangeClosed(1, 101).mapToObj(n -> "IU" + (5_600_000_000L + n))
                .toArray(String[]::new);
        for (String barcode : barcodes) {
            unit(phone, from, barcode, "AVAILABLE");
        }

        problem(send(units(phone, from, to, barcodes)), 422, "VALIDATION_FAILED");
        assertNothingMoved(phone);

        JsonNode created = created(send(units(phone, from, to, Arrays.copyOf(barcodes, 100))));

        assertThat(created.path("units").size()).isEqualTo(100);
        assertThat(totals(phone)).isEqualTo("101:0:101");
    }

    /** Criterion 9, A4, E9: a replay answers as before and moves nothing; a failed request leaves its key free. */
    @Test
    void theIdempotencyKeyMovesOnce() throws Exception {
        UUID source = stock(product, from, 5, 0);
        String token = token("WAREHOUSE_WORKER", warehouseA);
        String key = key();
        problem(send(token, key, quantity(from, to, 9)), 422, "NEGATIVE_STOCK_NOT_ALLOWED");

        var first = send(token, key, quantity(from, to, 2));
        var replay = send(token, key, quantity(from, to, 2));

        assertThat(replay.getStatus()).isEqualTo(201);
        assertThat(replay.getHeader("Location")).isEqualTo(first.getHeader("Location"));
        assertThat(json.readTree(replay.getContentAsString())).isEqualTo(created(first));
        assertThat(counters(source)).isEqualTo("3:0:3");
        assertThat(moves(product)).isEqualTo(1);
        problem(send(token, key, quantity(from, to, 1)), 422, "IDEMPOTENCY_KEY_REUSED");

        JsonNode missing = problem(send(token, null, quantity(from, to, 1)), 400, "VALIDATION_FAILED");
        assertThat(missing.path("errors").get(0).path("field").asString()).isEqualTo("Idempotency-Key");

        String running = key();
        Future<MockHttpServletResponse> held;
        try (Connection holder = lockProductRow(product)) {
            held = threads.submit(() -> send(token, running, quantity(from, to, 1)));
            awaitBlocked(1);
            problem(send(token, running, quantity(from, to, 1)), 409, "IDEMPOTENCY_KEY_IN_PROGRESS");
            holder.commit();
        }
        created(held.get(30, TimeUnit.SECONDS));
        assertThat(moves(product)).isEqualTo(2);
    }

    /** Opposite directions at the same moment: both take the locks in the same order, so neither deadlocks. */
    @Test
    void oppositeMovesRunOneAfterTheOther() throws Exception {
        UUID source = stock(product, from, 5, 0);
        UUID target = stock(product, to, 5, 0);

        List<Future<MockHttpServletResponse>> calls = new ArrayList<>();
        try (Connection holder = lockProductRow(product)) {
            calls.add(threads.submit(() -> send(quantity(from, to, 5))));
            calls.add(threads.submit(() -> send(quantity(to, from, 3))));
            awaitBlocked(2);
            holder.commit();
        }

        for (var call : calls) {
            created(call.get(30, TimeUnit.SECONDS));
        }
        assertThat(counters(source)).isEqualTo("3:0:3");
        assertThat(counters(target)).isEqualTo("7:0:7");
        assertThat(totals(product)).isEqualTo("10:0:10");
    }

    /** A move and a reservation of the same stock at the same moment: never is a reserved piece moved away. */
    @Test
    void aMoveAndAReservationSeeEachOther() throws Exception {
        jdbc.sql("""
                        INSERT INTO warehouse_summary (warehouse_id, code, name, country, active, source_version)
                        VALUES (?, ?, 'Hall', 'DE', true, 1)""")
                .params(warehouseA, "W-" + warehouseA.toString().substring(24)).update();
        UUID source = stock(product, from, 5, 0);
        UUID order = UUID.randomUUID();

        Future<MockHttpServletResponse> move;
        try (Connection holder = lockProductRow(product)) {
            move = threads.submit(() -> send(quantity(from, to, 5)));
            kafka.send("fulfillment.fulfillment-order.events", order.toString(), orderCreated(order, 5)).join();
            awaitBlocked(2);
            holder.commit();
        }
        var response = move.get(30, TimeUnit.SECONDS);
        await().atMost(Duration.ofSeconds(30)).until(() -> jdbc
                .sql("SELECT count(*) FROM reservation WHERE fulfillment_order_id = ?").param(order)
                .query(Long.class).single() == 1);

        // either the move came first and the order took the goods from the target, or the move is refused
        UUID reservedAt = jdbc.sql("""
                        SELECT s.location_id FROM reservation_allocation a
                        JOIN reservation r ON r.id = a.reservation_id JOIN stock_item s ON s.id = a.stock_item_id
                        WHERE r.fulfillment_order_id = ?""").param(order).query(UUID.class).single();
        if (response.getStatus() == 201) {
            assertThat(reservedAt).isEqualTo(to);
            assertThat(counters(source)).isEqualTo("0:0:0");
        } else {
            problem(response, 422, "RESERVED_STOCK_PROTECTED");
            assertThat(reservedAt).isEqualTo(from);
            assertThat(counters(source)).isEqualTo("5:5:0");
        }
        assertThat(totals(product)).isEqualTo("5:5:0");
    }

    /** Criterion 8 and the authorization section: staff only, in their warehouses; admins everywhere. */
    @Test
    void onlyStaffOfTheWarehouseMove() throws Exception {
        stock(product, from, 5, 0);
        String body = quantity(from, to, 1);

        problem(send(token("WAREHOUSE_WORKER", warehouseB), key(), body), 422, "INVALID_LOCATION");
        problem(send(token("WAREHOUSE_MANAGER"), key(), body), 422, "INVALID_LOCATION");
        problem(send(null, key(), body), 401, "UNAUTHENTICATED");
        problem(send("Bearer not-a-token", key(), body), 401, "UNAUTHENTICATED");
        problem(send(sellerToken(), key(), body), 403, "ACCESS_DENIED");
        for (String uri : List.of(MOVES, MOVES + "/" + UUID.randomUUID())) {
            problem(mvc.perform(get(uri)).andReturn().getResponse(), 401, "UNAUTHENTICATED");
            problem(fetch(sellerToken(), uri), 403, "ACCESS_DENIED");
        }
        assertNothingMoved(product);

        for (String token : List.of(token("WAREHOUSE_WORKER", warehouseA), token("WAREHOUSE_MANAGER", warehouseA),
                admin())) {
            created(send(token, key(), body));
        }
    }

    /** BR-2 and BR-7: the note reaches staff only, and no log or event. */
    @Test
    void theNoteIsForStaffOnly(CapturedOutput output) throws Exception {
        UUID phone = serialized();
        stock(phone, from, 1, 0);
        UUID unit = unit(phone, from, "IU5500000031", "AVAILABLE");

        UUID id = UUID.fromString(created(send(body(phone, from, to,
                "\"unitBarcodes\":[\"IU5500000031\"],\"note\":\"Ziegenbart carried it\""))).path("moveId").asString());

        assertThat(body(token("WAREHOUSE_WORKER", warehouseA), MOVES + "/" + id).path("note").asString())
                .isEqualTo("Ziegenbart carried it");
        assertThat(audit(id).toString()).doesNotContain("Ziegenbart");
        assertThat(body(sellerToken(), "/api/v1/inventory-units/{id}", unit).toString())
                .doesNotContain("Ziegenbart", worker.toString(), warehouseA.toString(), "B-02");
        assertThat(output.getAll()).doesNotContain("Ziegenbart");
    }

    /** Without the audit entry nothing is kept, and the key is free for the retry. */
    @Test
    void aFailureLeavesNothingBehind() throws Exception {
        UUID source = stock(product, from, 5, 0);
        String token = token("WAREHOUSE_WORKER", warehouseA);
        String key = key();
        executeAsOwner("""
                CREATE FUNCTION fail_move() RETURNS trigger LANGUAGE plpgsql AS
                'BEGIN RAISE EXCEPTION ''injected''; END';
                CREATE TRIGGER fail_move BEFORE INSERT ON outbox_event FOR EACH ROW
                WHEN (NEW.topic = 'audit.events' AND NEW.payload->'data'->>'sellerId' = '%s')
                EXECUTE FUNCTION fail_move()""".formatted(seller));
        try {
            assertThat(send(token, key, quantity(from, to, 1)).getStatus()).isEqualTo(500);
        } finally {
            executeAsOwner("DROP TRIGGER fail_move ON outbox_event; DROP FUNCTION fail_move()");
        }
        assertThat(counters(source)).isEqualTo("5:0:5");
        assertThat(stockItems(product)).isEqualTo(1);
        assertNothingMoved(product);

        created(send(token, key, quantity(from, to, 1)));
    }

    /** The read side of the use case: scope, filters, sort and fields. */
    @Test
    void staffListTheMovesOfTheirWarehouses() throws Exception {
        UUID third = location(warehouseA, "C-03");
        UUID inB = location(warehouseB, "B-01");
        UUID inB2 = location(warehouseB, "B-03");
        UUID cup = product("CUP");
        stock(product, from, 9, 0);
        stock(cup, inB, 1, 0);
        String both = token("WAREHOUSE_WORKER", warehouseA, warehouseB);
        String first = id(send(both, key(), quantity(from, to, 3)));
        String second = id(send(both, key(), quantity(to, third, 1)));
        String other = id(send(both, key(), quantity(cup, inB, inB2, 1)));
        createdAt(first, "2026-01-01T00:00:00Z");
        createdAt(second, "2026-02-01T00:00:00Z");
        createdAt(other, "2026-03-01T00:00:00Z");
        String own = token("WAREHOUSE_WORKER", warehouseA);
        String mine = MOVES + "?productId=" + product;
        // the moves of other tests are in the table too
        String ofA = MOVES + "?warehouseId=" + warehouseA;
        String ofB = MOVES + "?warehouseId=" + warehouseB;

        assertThat(ids(body(own, MOVES))).containsExactly(second, first);
        assertThat(ids(body(both, MOVES))).containsExactly(other, second, first);
        assertThat(ids(body(admin(), ofA + "&sort=createdAt,asc"))).containsExactly(first, second);
        assertThat(ids(body(own, ofB))).isEmpty();
        assertThat(ids(body(token("WAREHOUSE_WORKER"), mine))).isEmpty();
        assertThat(ids(body(both, mine))).containsExactly(second, first);
        assertThat(ids(body(own, MOVES + "?locationId=" + to))).containsExactly(second, first);
        assertThat(ids(body(own, MOVES + "?locationId=" + from))).containsExactly(first);
        assertThat(ids(body(own, MOVES + "?locationId=" + inB))).isEmpty();
        assertThat(ids(body(both, MOVES + "?createdFrom=2026-02-01T00:00:00Z&createdTo=2026-03-01T00:00:00Z")))
                .containsExactly(second);
        JsonNode paged = body(own, MOVES + "?size=1&page=1");
        assertThat(ids(paged)).containsExactly(first);
        assertThat(paged.path("page").path("totalElements").asInt()).isEqualTo(2);
        assertThat(body(own, mine).path("content").get(0).propertyNames()).containsExactlyInAnyOrder("moveId",
                "productId", "sku", "sellerId", "warehouseId", "fromLocationId", "fromLocationCode", "toLocationId",
                "toLocationCode", "quantity", "movedByUserId", "movedAt");

        problem(fetch(own, MOVES + "/" + other), 404, "RESOURCE_NOT_FOUND");
        problem(fetch(own, MOVES + "/" + UUID.randomUUID()), 404, "RESOURCE_NOT_FOUND");
        assertThat(body(admin(), MOVES + "/" + other).path("sku").asString()).isEqualTo("CUP");
        for (String query : List.of("?createdFrom=yesterday", "?sort=sku", "?size=101", "?warehouseId=x",
                "?createdTo=%2B1000000000-01-01T00:00:00Z")) {
            problem(fetch(own, MOVES + query), 400, "VALIDATION_FAILED");
        }
        problem(fetch(own, MOVES + "/abc"), 400, "VALIDATION_FAILED");
    }

    private Connection lockProductRow(UUID productId) throws Exception {
        Connection holder = dataSource.getConnection();
        holder.setAutoCommit(false);
        try (PreparedStatement statement = holder.prepareStatement(
                "SELECT 1 FROM product_stock WHERE product_id = ? FOR UPDATE")) {
            statement.setObject(1, productId);
            statement.executeQuery();
        }
        return holder;
    }

    private void awaitBlocked(int waiting) {
        await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.sql("""
                        SELECT count(*) FROM pg_stat_activity
                        WHERE datname = current_database() AND wait_event_type = 'Lock'""")
                .query(Long.class).single() == waiting);
    }

    private String orderCreated(UUID orderId, int quantity) {
        return """
                {"specversion":"1.0","id":"%s","source":"/fulfillment-service",
                 "type":"fulfillment.FulfillmentOrderCreated.v1","subject":"%s","time":"2026-12-24T10:00:00.000Z",
                 "datacontenttype":"application/json","sellerid":"%s","data":
                 {"orderId":"%s","orderNumber":"FO-00000001","sellerId":"%s","orderType":"STANDARD",
                  "externalOrderReference":"113-1","salesChannel":"Etsy","lines":[{"lineId":"%s","productId":"%s",
                  "sku":"MUG","trackingMode":"QUANTITY","quantity":%d}],"recipientCountry":"DE",
                  "createdAt":"2026-12-24T10:00:00.000Z"}}"""
                .formatted(UUID.randomUUID(), orderId, seller, orderId, seller, UUID.randomUUID(), product, quantity);
    }

    private UUID serialized() {
        return product(seller, "PHONE-" + UUID.randomUUID(), "Phone", "SERIALIZED", true);
    }

    private UUID location(String type, String code, boolean active) {
        UUID id = location(warehouseA, code);
        jdbc.sql("UPDATE location_summary SET type = ?, active = ? WHERE location_id = ?")
                .params(type, active, id).update();
        return id;
    }

    /** A stock item whose counters are part of the product totals. */
    private UUID stock(UUID productId, UUID locationId, int onHand, int reserved) {
        jdbc.sql("INSERT INTO product_stock (product_id, seller_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(productId, seller).update();
        jdbc.sql("UPDATE product_stock SET on_hand = on_hand + ?, reserved = reserved + ? WHERE product_id = ?")
                .params(onHand, reserved, productId).update();
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO stock_item (id, seller_id, product_id, tracking_mode, warehouse_id, location_id,
                                                on_hand, reserved)
                        SELECT ?, ?, p.product_id, p.tracking_mode, l.warehouse_id, l.location_id, ?, ?
                        FROM product_summary p, location_summary l WHERE p.product_id = ? AND l.location_id = ?""")
                .params(id, seller, onHand, reserved, productId, locationId).update();
        return id;
    }

    private UUID unit(UUID productId, UUID locationId, String barcode, String status) {
        return unitAt(productId, warehouseA, locationId, barcode, status, "2026-01-01T00:00:00Z");
    }

    private void reservedUnit(UUID productId, String barcode) {
        UUID reservation = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO reservation (id, fulfillment_order_id, seller_id, warehouse_id, recipient_country,
                                                 reserved_at)
                        VALUES (?, ?, ?, ?, 'DE', now())""")
                .params(reservation, UUID.randomUUID(), seller, warehouseA).update();
        jdbc.sql("""
                        INSERT INTO inventory_unit (id, barcode, seller_id, product_id, warehouse_id, location_id,
                                                    status, current_reservation_id, source_shipment_id)
                        VALUES (?, ?, ?, ?, ?, ?, 'RESERVED', ?, ?)""")
                .params(UUID.randomUUID(), barcode, seller, productId, warehouseA, from, reservation,
                        UUID.randomUUID())
                .update();
    }

    private void createdAt(String moveId, String at) {
        executeAsOwner("UPDATE stock_move SET created_at = '" + at + "' WHERE id = '" + moveId + "'");
    }

    private String counters(UUID item) {
        return jdbc.sql("SELECT on_hand || ':' || reserved || ':' || available FROM stock_item WHERE id = ?")
                .param(item).query(String.class).single();
    }

    private String totals(UUID productId) {
        return jdbc.sql("""
                        SELECT on_hand || ':' || reserved || ':' || available FROM product_stock WHERE product_id = ?""")
                .param(productId).query(String.class).single();
    }

    private long stockItems(UUID productId) {
        return jdbc.sql("SELECT count(*) FROM stock_item WHERE product_id = ?").param(productId)
                .query(Long.class).single();
    }

    private long moves(UUID productId) {
        return jdbc.sql("SELECT count(*) FROM stock_move WHERE product_id = ?").param(productId)
                .query(Long.class).single();
    }

    private void assertNothingMoved(UUID productId) {
        assertThat(moves(productId)).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM stock_movement WHERE product_id = ?").param(productId)
                .query(Long.class).single()).isZero();
    }

    /** The topics of every outbox event about one of these IDs. */
    private List<String> eventsAbout(UUID... ids) {
        return jdbc.sql("SELECT topic FROM outbox_event WHERE subject IN (:ids)")
                .param("ids", Arrays.stream(ids).map(UUID::toString).toList())
                .query(String.class).list();
    }

    private JsonNode audit(UUID moveId) {
        return json.readTree(jdbc.sql("""
                        SELECT payload::text FROM outbox_event WHERE subject = ? AND topic = 'audit.events'""")
                .param(moveId.toString()).query(String.class).single()).path("data");
    }

    private String quantity(UUID source, UUID target, int quantity) {
        return quantity(product, source, target, quantity);
    }

    private String quantity(UUID source, UUID target, int quantity, String more) {
        return body(product, source, target, "\"quantity\":" + quantity + more);
    }

    private static String quantity(UUID productId, UUID source, UUID target, int quantity) {
        return body(productId, source, target, "\"quantity\":" + quantity);
    }

    private static String units(UUID productId, UUID source, UUID target, String... barcodes) {
        String list = Arrays.stream(barcodes).map(b -> "\"" + b + "\"").collect(Collectors.joining(","));
        return body(productId, source, target, "\"unitBarcodes\":[" + list + "]");
    }

    private static String body(UUID productId, UUID source, UUID target, String fields) {
        return "{\"productId\":\"%s\",\"fromLocationId\":\"%s\",\"toLocationId\":\"%s\",%s}"
                .formatted(productId, source, target, fields);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private String token(String role, UUID... warehouses) {
        return "Bearer " + TestTokens.token(worker.toString(), List.of(role), null,
                Arrays.stream(warehouses).map(UUID::toString).toList());
    }

    private MockHttpServletResponse send(String body) throws Exception {
        return send(token("WAREHOUSE_WORKER", warehouseA), key(), body);
    }

    private MockHttpServletResponse send(String authorization, String key, String body) throws Exception {
        var request = post(MOVES).contentType(MediaType.APPLICATION_JSON).content(body);
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse fetch(String authorization, String uri) throws Exception {
        return mvc.perform(get(URI.create(uri)).header("Authorization", authorization)).andReturn().getResponse();
    }

    private JsonNode created(MockHttpServletResponse response) throws Exception {
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(201);
        return json.readTree(response.getContentAsString());
    }

    private String id(MockHttpServletResponse response) throws Exception {
        return created(response).path("moveId").asString();
    }

    private List<String> ids(JsonNode page) {
        return page.path("content").valueStream().map(m -> m.path("moveId").asString()).toList();
    }

    private JsonNode problem(MockHttpServletResponse response, int status, String code) throws Exception {
        JsonNode problem = json.readTree(response.getContentAsString());
        assertThat(response.getStatus()).as(problem.toString()).isEqualTo(status);
        assertThat(problem.path("code").asString()).isEqualTo(code);
        return problem;
    }
}
