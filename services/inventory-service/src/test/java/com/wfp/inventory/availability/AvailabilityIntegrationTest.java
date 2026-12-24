package com.wfp.inventory.availability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inventory.support.IntegrationTestBase;
import com.wfp.inventory.support.TestTokens;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** UC-INVENTORY-011 over HTTP against PostgreSQL. */
class AvailabilityIntegrationTest extends IntegrationTestBase {

    private static final String URL = "/internal/v1/availability-checks";

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired JdbcClient jdbc;
    @Autowired DataSource dataSource;
    @Autowired KafkaTemplate<Object, Object> kafka;

    private final UUID seller = UUID.randomUUID();
    private UUID warehouseA;
    private UUID warehouseB;
    private UUID p;
    private UUID q;

    @BeforeEach
    void readModels() {
        warehouseA = warehouse(true);
        warehouseB = warehouse(true);
        p = product(seller, true);
        q = product(seller, true);
    }

    /** Criterion 1. */
    @Test
    void fiveAvailableUnitsShipFiveButNotSix() throws Exception {
        stock(p, warehouseA, "STORAGE", true, 7, 2);

        check(line(p, 5)).andExpect(jsonPath("$.fulfillable").value(true)).andExpect(jsonPath("$.shortages").isEmpty());
        assertShortages(check(line(p, 6)), shortage(p, 6, 5, "INSUFFICIENT_STOCK"));
    }

    /** Criterion 2 and BR-4: the answer has exactly these fields, so no warehouse data. */
    @Test
    void stockSplitOverTwoWarehousesCannotShipTogether() throws Exception {
        stock(p, warehouseA, "STORAGE", true, 3, 0);
        stock(p, warehouseB, "STORAGE", true, 3, 0);

        assertShortages(check(line(p, 5)), shortage(p, 5, 6, "NOT_IN_SINGLE_WAREHOUSE"));
    }

    /** Criterion 3 and A1. */
    @Test
    void productsInDifferentWarehousesAreAllListed() throws Exception {
        stock(p, warehouseA, "STORAGE", true, 2, 0);
        stock(q, warehouseB, "STORAGE", true, 2, 0);

        assertShortages(check(line(p, 1), line(q, 1)), shortage(p, 1, 2, "NOT_IN_SINGLE_WAREHOUSE"),
                shortage(q, 1, 2, "NOT_IN_SINGLE_WAREHOUSE"));
    }

    /** Criterion 4. */
    @Test
    void onlyTheShortProductIsListed() throws Exception {
        stock(p, warehouseA, "STORAGE", true, 1, 0);
        stock(q, warehouseB, "STORAGE", true, 2, 0);

        assertShortages(check(line(p, 2), line(q, 1)), shortage(p, 2, 1, "INSUFFICIENT_STOCK"));
    }

    /** Criterion 5, A3 and A2: an inactive product; a product without any stock. */
    @Test
    void inactiveProductsAndProductsWithoutStockAreListed() throws Exception {
        UUID inactive = product(seller, false);
        stock(inactive, warehouseA, "STORAGE", true, 9, 0);

        assertShortages(check(line(inactive, 1), line(q, 1)), shortage(inactive, 1, 9, "PRODUCT_INACTIVE"),
                shortage(q, 1, 0, "INSUFFICIENT_STOCK"));
    }

    /** Criterion 6 and E5. */
    @ParameterizedTest
    @ValueSource(strings = {"SERVICE", "ADMIN"})
    void technicalAndAdminCallersNameTheSeller(String role) throws Exception {
        stock(p, warehouseA, "STORAGE", true, 1, 0);
        String token = token(role, null);

        perform(token, body(null, line(p, 1))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("sellerId"));
        String asSeller = perform(token("SELLER", seller), body(null, line(p, 2)))
                .andReturn().getResponse().getContentAsString();
        String asOther = perform(token, body(seller, line(p, 2))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(asOther)).isEqualTo(json.readTree(asSeller));
    }

    /** Criterion 7, BR-2, and UC-INVENTORY-019: stock at a deactivated location or warehouse does not count. */
    @ParameterizedTest
    @CsvSource({"STORAGE,false,true", "RECEIVING,true,true", "PACKING,true,true", "SHIPPING,true,true",
            "QUARANTINE,true,true", "STORAGE,true,false"})
    void stockThatCannotBeReservedIsNotCounted(String type, boolean locationActive, boolean warehouseActive)
            throws Exception {
        stock(p, warehouse(warehouseActive), type, locationActive, 4, 0);
        stock(p, warehouseA, "STORAGE", true, 1, 0);
        jdbc.sql("UPDATE product_stock SET quarantined = 3 WHERE product_id = ?").param(p).update();

        assertShortages(check(line(p, 2)), shortage(p, 2, 1, "INSUFFICIENT_STOCK"));
    }

    /** UC-INVENTORY-019 criterion 2, availability part: the location event takes the stock out. */
    @Test
    void aLocationDeactivationEventRemovesItsStockFromTheAnswer() throws Exception {
        UUID location = stock(p, warehouseA, "STORAGE", true, 2, 0);
        check(line(p, 2)).andExpect(jsonPath("$.fulfillable").value(true));

        kafka.send("warehouse.location.events", location.toString(), """
                {"specversion":"1.0","id":"%s","source":"/warehouse-service",
                 "type":"warehouse.LocationDeactivated.v1","subject":"%s","time":"2026-10-07T14:03:22.123Z",
                 "datacontenttype":"application/json",
                 "data":{"version":2,"locationId":"%s","warehouseId":"%s","code":"A-01","type":"STORAGE",
                         "active":false}}
                """.formatted(UUID.randomUUID(), location, location, warehouseA)).get();

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertShortages(check(line(p, 2)),
                shortage(p, 2, 0, "INSUFFICIENT_STOCK")));
    }

    /** Criterion 8 and BR-1: it answers while another transaction locks the stock, and writes nothing. */
    @Test
    void theCheckTakesNoLocksAndWritesNothing() throws Exception {
        stock(p, warehouseA, "STORAGE", true, 2, 0);
        List<Map<String, Object>> before = written();

        try (var connection = dataSource.getConnection(); var lock = connection.createStatement()) {
            connection.setAutoCommit(false);
            try {
                lock.executeQuery("SELECT * FROM product_stock WHERE seller_id = '" + seller + "' FOR UPDATE");
                lock.executeQuery("SELECT * FROM stock_item WHERE seller_id = '" + seller + "' FOR UPDATE");
                assertTimeoutPreemptively(Duration.ofSeconds(10),
                        () -> check(line(p, 2)).andExpect(jsonPath("$.fulfillable").value(true)));
            } finally {
                connection.rollback();
            }
        }
        check(line(p, 3));

        assertThat(written()).isEqualTo(before);
    }

    /** Criterion 9 and E3. */
    @Test
    void aSellerMayOnlyRepeatTheOwnSellerId() throws Exception {
        perform(token("SELLER", seller), body(seller, line(p, 1))).andExpect(status().isOk());
        perform(token("SELLER", seller), body(UUID.randomUUID(), line(p, 1))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("sellerId"));
    }

    /** Criterion 10, E6: unknown products and another seller's look the same. */
    @Test
    void foreignAndUnknownProductsAreRefused() throws Exception {
        UUID foreign = product(UUID.randomUUID(), true);

        for (UUID bad : List.of(foreign, UUID.randomUUID())) {
            check(line(p, 1), line(bad, 1)).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors.length()").value(1))
                    .andExpect(jsonPath("$.errors[0].field").value("lines[1].productId"));
        }
    }

    /** Criterion 10, E4 and TL-12. */
    @Test
    void theLimitsOfTheLinesAreEnforced() throws Exception {
        invalid(body(null), "lines");
        invalid(body(null, hundredAndOneLines()), "lines");
        invalid(body(null, line(p, 0)), "lines[0].quantity");
        invalid(body(null, line(p, 100_001)), "lines[0].quantity");
        invalid(body(null, line(p, 1), line(p, 1)), "lines[1].productId");
        invalid("{\"lines\":[{\"quantity\":1}]}", "lines[0].productId");
        invalid("{\"lines\":[{\"productId\":\"" + p + "\"}]}", "lines[0].quantity");
        invalid("{\"lines\":[null]}", "lines[0]");
        invalid("{\"recipientCountry\":\"usa\",\"lines\":[{\"productId\":\"" + p + "\",\"quantity\":1}]}",
                "recipientCountry");
    }

    /** TL-12, the largest allowed request. */
    @Test
    void aHundredLinesOfTheLargestQuantityAreAccepted() throws Exception {
        List<Object> lines = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            lines.add(line(product(seller, true), 100_000));
        }

        check(lines.toArray()).andExpect(status().isOk()).andExpect(jsonPath("$.shortages.length()").value(100));
    }

    /** Criterion 10, E4. */
    @ParameterizedTest
    @ValueSource(strings = {"{", "{\"lines\":[{\"productId\":\"x\",\"quantity\":1}]}",
            "{\"lines\":[{\"productId\":\"0198c3a0-0000-7000-8000-0000000000d1\",\"quantity\":\"1\"}]}",
            "{\"lines\":[{\"productId\":\"0198c3a0-0000-7000-8000-0000000000d1\",\"quantity\":1.5}]}"})
    void malformedRequestsAre400(String body) throws Exception {
        perform(token("SELLER", seller), body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    /** Criterion 11, E2. */
    @ParameterizedTest
    @ValueSource(strings = {"WAREHOUSE_WORKER", "WAREHOUSE_MANAGER"})
    void staffWithoutAdminAreForbidden(String role) throws Exception {
        perform(token(role, null), body(seller, line(p, 1))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    /** Criterion 11, E1. */
    @Test
    void aMissingOrInvalidTokenIsUnauthenticated() throws Exception {
        mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body(null, line(p, 1))))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        perform("Bearer not-a-token", body(null, line(p, 1))).andExpect(status().isUnauthorized());
    }

    private ResultActions check(Object... lines) throws Exception {
        return perform(token("SELLER", seller), body(null, lines));
    }

    private ResultActions perform(String token, String body) throws Exception {
        return mvc.perform(post(URL).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private void invalid(String body, String field) throws Exception {
        perform(token("SELLER", seller), body).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
    }

    /** The whole answer: nothing but the contract of TL-32. */
    private void assertShortages(ResultActions result, Map<?, ?>... shortages) throws Exception {
        String answer = result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode expected = json.readTree(json.writeValueAsString(
                Map.of("fulfillable", false, "shortages", List.of(shortages))));
        assertThat(json.readTree(answer)).isEqualTo(expected);
    }

    private static Map<String, Object> shortage(UUID productId, int requested, int availableTotal, String reason) {
        return Map.of("productId", productId, "requested", requested, "availableTotal", availableTotal,
                "reason", reason);
    }

    private static Map<String, Object> line(UUID productId, int quantity) {
        return Map.of("productId", productId, "quantity", quantity);
    }

    private static Object[] hundredAndOneLines() {
        return java.util.stream.IntStream.range(0, 101).mapToObj(i -> line(UUID.randomUUID(), 1)).toArray();
    }

    /** The request as fulfillment-service sends it. */
    private String body(UUID sellerId, Object... lines) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sellerId", sellerId);
        body.put("recipientCountry", "TR");
        body.put("lines", List.of(lines));
        return json.writeValueAsString(body);
    }

    private static String token(String role, UUID sellerId) {
        return "Bearer " + TestTokens.token(TestTokens.USER_ID.toString(), List.of(role),
                sellerId == null ? null : sellerId.toString(), null);
    }

    private List<Map<String, Object>> written() {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(jdbc.sql("""
                SELECT (SELECT count(*) FROM outbox_event) AS outbox,
                       (SELECT count(*) FROM idempotency_record) AS idempotency""").query().listOfRows());
        rows.addAll(jdbc.sql("SELECT * FROM product_stock WHERE seller_id = ? ORDER BY product_id")
                .param(seller).query().listOfRows());
        rows.addAll(jdbc.sql("SELECT * FROM stock_item WHERE seller_id = ? ORDER BY id")
                .param(seller).query().listOfRows());
        rows.addAll(jdbc.sql("SELECT * FROM stock_movement WHERE seller_id = ?").param(seller).query().listOfRows());
        return rows;
    }

    private UUID warehouse(boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO warehouse_summary (warehouse_id, code, name, country, active, source_version)
                        VALUES (?, 'WH', 'Main', 'TR', ?, 1)""")
                .params(id, active).update();
        return id;
    }

    private UUID product(UUID sellerId, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO product_summary (product_id, seller_id, sku, name, tracking_mode, active,
                                                     tracking_mode_locked, source_version)
                        VALUES (?, ?, 'SKU', 'Mug', 'QUANTITY', ?, true, 1)""")
                .params(id, sellerId, active).update();
        return id;
    }

    /** Stock of the seller at a new location; returns the location ID. */
    private UUID stock(UUID productId, UUID warehouseId, String locationType, boolean locationActive, int onHand,
                       int reserved) {
        UUID location = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO location_summary (location_id, warehouse_id, code, type, active, source_version)
                        VALUES (?, ?, 'A-01', ?, ?, 1)""")
                .params(location, warehouseId, locationType, locationActive).update();
        jdbc.sql("INSERT INTO product_stock (product_id, seller_id) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(productId, seller).update();
        jdbc.sql("""
                        INSERT INTO stock_item (id, seller_id, product_id, tracking_mode, warehouse_id, location_id,
                                                on_hand, reserved)
                        VALUES (?, ?, ?, 'QUANTITY', ?, ?, ?, ?)""")
                .params(UUID.randomUUID(), seller, productId, warehouseId, location, onHand, reserved).update();
        return location;
    }
}
