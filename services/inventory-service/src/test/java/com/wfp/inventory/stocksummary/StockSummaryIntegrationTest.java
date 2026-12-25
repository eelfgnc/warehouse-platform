package com.wfp.inventory.stocksummary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inventory.support.SellerViewTestBase;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;

/** UC-INVENTORY-001, list and one product. */
class StockSummaryIntegrationTest extends SellerViewTestBase {

    private static final String LIST = "/api/v1/stock-summaries";
    private static final String ONE = "/api/v1/stock-summaries/{productId}";

    @Autowired KafkaTemplate<Object, Object> kafka;

    /**
     * UC-INVENTORY-001 criteria 1 and 3, UC-INVENTORY-019 (a new product is listed with zeros), through the events
     * that build the stock.
     */
    @Test
    void putAwaysInTwoWarehousesAndAReservationGiveOneEntryWithSums() throws Exception {
        UUID product = UUID.randomUUID();
        send("catalog.product.events", "catalog.ProductCreated.v1", product, """
                {"productId":"%s","sellerId":"%s","sku":"E2E-1","name":"Lamp","trackingMode":"QUANTITY",
                 "active":true,"trackingModeLocked":false,"version":1}""".formatted(product, seller));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(
                body(sellerToken(), LIST).path("content")).hasSize(1));
        assertTotals(body(sellerToken(), ONE, product), 0, 0, 0, 0);

        UUID first = warehouse("DE");
        UUID second = warehouse("FR");
        putAway(product, first, location(first), 4);
        putAway(product, second, location(second), 6);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(body(sellerToken(), ONE, product).path("onHand").asInt()).isEqualTo(10));
        reserve(product, 3);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(body(sellerToken(), ONE, product).path("reserved").asInt()).isEqualTo(3));

        JsonNode list = body(sellerToken(), LIST);
        assertThat(list.path("page").path("totalElements").asInt()).isEqualTo(1);
        assertTotals(list.path("content").get(0), 10, 7, 3, 0);
    }

    /** UC-INVENTORY-001 criterion 2 and BR-2: quarantined goods are only in {@code quarantined}. */
    @Test
    void quarantinedGoodsAreShownApart() throws Exception {
        UUID product = product("Q-1");
        totals(product, seller, 10, 3, 5, "2026-12-01T00:00:00Z");

        assertTotals(body(sellerToken(), ONE, product), 10, 7, 3, 5);
    }

    /** ADR-0017 C, BR-1: exactly the fields of the use case, nothing about warehouses, locations or actors. */
    @Test
    void theEntryHasOnlyTheFieldsOfTheUseCase() throws Exception {
        UUID product = product("F-1");
        totals(product, seller, 1, 0, 0, "2026-12-01T00:00:00Z");

        assertThat(body(sellerToken(), ONE, product).propertyNames()).containsExactlyInAnyOrder("productId", "sku",
                "name", "trackingMode", "active", "onHand", "available", "reserved", "quarantined", "lowStock");

        threshold(product, seller, 5, "LOW");
        JsonNode entry = body(sellerToken(), ONE, product);
        assertThat(entry.path("threshold").asInt()).isEqualTo(5);
        assertThat(entry.path("thresholdVersion").isIntegralNumber()).isTrue();
        assertThat(entry.path("thresholdVersion").asInt()).isZero();
        assertThat(entry.path("lowStock").asBoolean()).isTrue();
    }

    /** A1: a product without a totals row (read model ahead of its creation event) is listed with zeros. */
    @Test
    void aKnownProductWithoutStockHasZeros() throws Exception {
        UUID product = product("Z-1");

        assertTotals(body(sellerToken(), ONE, product), 0, 0, 0, 0);
        assertThat(body(sellerToken(), LIST).path("content")).hasSize(1);
    }

    /** Stock of a product whose details have not arrived has no SKU or name to show: it is not listed yet. */
    @Test
    void stockOfAnUnknownProductIsNotListed() throws Exception {
        UUID unknown = UUID.randomUUID();
        totals(unknown, seller, 5, 0, 0, "2026-12-01T00:00:00Z");

        assertThat(body(sellerToken(), LIST).path("content")).isEmpty();
        call(sellerToken(), ONE, unknown).andExpect(status().isNotFound());
    }

    /** UC-INVENTORY-001 criterion 4; a product without threshold is not low. */
    @Test
    void lowStockFiltersByTheStoredAlertState() throws Exception {
        UUID low = product("L-1");
        UUID ok = product("L-2");
        product("L-3");
        threshold(low, seller, 10, "LOW");
        threshold(ok, seller, 1, "OK");

        JsonNode filtered = body(sellerToken(), LIST + "?lowStock=true");
        assertThat(values(filtered, "sku")).containsExactly("L-1");
        assertThat(filtered.path("page").path("totalElements").asInt()).isEqualTo(1);
        assertThat(values(body(sellerToken(), LIST + "?lowStock=false&sort=sku"), "sku"))
                .containsExactly("L-2", "L-3");
    }

    /** UC-INVENTORY-001 criterion 5, A4 and TL-20. */
    @Test
    void anInactiveProductWithStockIsListed() throws Exception {
        UUID product = product(seller, "I-1", "Old mug", "QUANTITY", false);
        totals(product, seller, 2, 0, 0, "2026-12-01T00:00:00Z");

        JsonNode entry = body(sellerToken(), LIST).path("content").get(0);

        assertThat(entry.path("active").asBoolean()).isFalse();
        assertThat(entry.path("onHand").asInt()).isEqualTo(2);
    }

    /** A3 and the productId filter: q searches SKU and name, and wildcards are plain characters. */
    @Test
    void searchesSkuAndName() throws Exception {
        product(seller, "ABC-1", "Green mug", "QUANTITY", true);
        UUID lamp = product(seller, "XYZ_2", "Lamp 50%", "QUANTITY", true);

        assertThat(values(body(sellerToken(), LIST + "?q={q}", "abc"), "sku")).containsExactly("ABC-1");
        assertThat(values(body(sellerToken(), LIST + "?q={q}", " GREEN "), "sku")).containsExactly("ABC-1");
        assertThat(values(body(sellerToken(), LIST + "?q={q}", "_"), "sku")).containsExactly("XYZ_2");
        assertThat(values(body(sellerToken(), LIST + "?q={q}", "%"), "sku")).containsExactly("XYZ_2");
        assertThat(values(body(sellerToken(), LIST + "?q={q}", "\\"), "sku")).isEmpty();
        assertThat(values(body(sellerToken(), LIST + "?q="), "sku")).hasSize(2);
        assertThat(values(body(sellerToken(), LIST + "?productId={id}", lamp), "sku")).containsExactly("XYZ_2");
    }

    /** UC-INVENTORY-001 criterion 6 and BR-7. */
    @Test
    void sortsByTheAllowedFieldsAndPages() throws Exception {
        UUID older = product(seller, "b-1", "Alpha", "QUANTITY", true);
        UUID newer = product(seller, "A-2", "Beta", "QUANTITY", true);
        UUID bare = product(seller, "c-3", "Gamma", "QUANTITY", true);
        totals(older, seller, 9, 0, 0, "2026-12-01T00:00:00Z");
        totals(newer, seller, 9, 8, 0, "2026-12-02T00:00:00Z");

        assertThat(values(body(sellerToken(), LIST), "sku")).containsExactly("A-2", "b-1", "c-3");
        assertThat(values(body(sellerToken(), LIST + "?sort=createdAt,asc"), "sku"))
                .containsExactly("c-3", "b-1", "A-2");
        assertThat(values(body(sellerToken(), LIST + "?sort=sku"), "sku")).containsExactly("A-2", "b-1", "c-3");
        assertThat(values(body(sellerToken(), LIST + "?sort=name,desc"), "sku")).containsExactly("c-3", "A-2", "b-1");
        assertThat(values(body(sellerToken(), LIST + "?sort=available,desc"), "sku"))
                .containsExactly("b-1", "A-2", "c-3");
        assertThat(values(body(sellerToken(), LIST + "?sort=available,asc&sort=sku,desc"), "sku"))
                .containsExactly("c-3", "A-2", "b-1");

        JsonNode second = body(sellerToken(), LIST + "?sort=sku&size=2&page=1");
        assertThat(values(second, "productId")).containsExactly(bare.toString());
        assertThat(second.path("page").path("totalElements").asInt()).isEqualTo(3);
        assertThat(second.path("page").path("totalPages").asInt()).isEqualTo(2);
    }

    /** UC-INVENTORY-001 E4 and the validations table. */
    @ParameterizedTest
    @ValueSource(strings = {"?sort=onHand", "?sort=sku,up", "?sort=warehouseId", "?lowStock=yes",
            "?productId=1", "?size=0", "?size=101", "?page=-1"})
    void invalidQueryParametersAreRejected(String query) throws Exception {
        call(sellerToken(), LIST + query).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u0000", "201"})
    void aSearchWithNulOrMoreThan200CharactersIsRejected(String text) throws Exception {
        call(sellerToken(), LIST + "?q={q}", text.equals("201") ? "a".repeat(201) : text).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("q"));
    }

    /** UC-INVENTORY-001 criterion 8, E3 and BR-5. */
    @Test
    void aSellerNeverSeesAnotherSellersProducts() throws Exception {
        UUID other = UUID.randomUUID();
        UUID foreign = product(other, "O-1", "Mug", "QUANTITY", true);
        totals(foreign, other, 3, 0, 0, "2026-12-01T00:00:00Z");

        assertThat(body(sellerToken(), LIST).path("page").path("totalElements").asInt()).isZero();
        assertThat(body(sellerToken(), LIST + "?sellerId={id}", other).path("content")).isEmpty();
        assertThat(body(sellerToken(), LIST + "?productId={id}", foreign).path("content")).isEmpty();
        assertThat(body(sellerToken(), LIST + "?sellerId=nonsense").path("content")).isEmpty();
        call(sellerToken(), ONE, foreign).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        call(sellerToken(), ONE, UUID.randomUUID()).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        call(sellerToken(), ONE, "1").andExpect(status().isBadRequest());
    }

    /** A2: an admin filters by sellerId, or reads every seller's product. */
    @Test
    void anAdminReadsAnySellerAndMayFilter() throws Exception {
        UUID product = product("AD-1");
        String admin = token(List.of("ADMIN"), null);

        assertThat(values(body(admin, LIST + "?sellerId={id}", seller), "sku")).containsExactly("AD-1");
        assertThat(body(admin, LIST + "?sellerId={id}", UUID.randomUUID()).path("content")).isEmpty();
        assertThat(body(admin, LIST + "?size=100").path("page").path("totalElements").asInt()).isPositive();
        assertThat(body(admin, ONE, product).path("sku").asString()).isEqualTo("AD-1");
        call(admin, LIST + "?sellerId=1").andExpect(status().isBadRequest());
    }

    /** UC-INVENTORY-001 criteria 9 and 10, E1 and E2. */
    @ParameterizedTest
    @ValueSource(strings = {"WAREHOUSE_WORKER", "WAREHOUSE_MANAGER", "SERVICE"})
    void otherRolesAreForbidden(String role) throws Exception {
        for (String uri : List.of(LIST, LIST + "/" + UUID.randomUUID())) {
            call(token(List.of(role), null), uri).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
    }

    @Test
    void aRequestWithoutTokenIsUnauthenticated() throws Exception {
        for (String uri : List.of(LIST, LIST + "/" + UUID.randomUUID())) {
            call("", uri).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
    }

    private static void assertTotals(JsonNode entry, int onHand, int available, int reserved, int quarantined) {
        assertThat(List.of(entry.path("onHand").asInt(), entry.path("available").asInt(),
                entry.path("reserved").asInt(), entry.path("quarantined").asInt()))
                .containsExactly(onHand, available, reserved, quarantined);
    }

    private UUID warehouse(String country) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO warehouse_summary (warehouse_id, code, name, country, active, source_version)
                        VALUES (?, ?, 'Warehouse', ?, true, 1)""")
                .params(id, "S-" + id.toString().substring(24), country).update();
        return id;
    }

    private UUID location(UUID warehouseId) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO location_summary (location_id, warehouse_id, code, type, active, source_version)
                        VALUES (?, ?, 'A-01', 'STORAGE', true, 1)""")
                .params(id, warehouseId).update();
        return id;
    }

    private void putAway(UUID product, UUID warehouse, UUID location, int quantity) {
        send("inbound.inbound-shipment.events", "inbound.InboundPutAwayRecorded.v1", product, """
                {"shipmentId":"%s","shipmentNumber":"IN-00000001","sellerId":"%s","warehouseId":"%s",
                 "putAwayId":"%s","items":[{"productId":"%s","trackingMode":"QUANTITY","locationId":"%s",
                 "quantity":%d,"units":[]}],"recordedByUserId":"%s","recordedAt":"2026-12-01T10:00:00.000Z"}"""
                .formatted(UUID.randomUUID(), seller, warehouse, UUID.randomUUID(), product, location, quantity,
                        UUID.randomUUID()));
    }

    private void reserve(UUID product, int quantity) {
        UUID order = UUID.randomUUID();
        send("fulfillment.fulfillment-order.events", "fulfillment.FulfillmentOrderCreated.v1", order, """
                {"orderId":"%s","orderNumber":"FO-00000001","sellerId":"%s","orderType":"STANDARD",
                 "lines":[{"lineId":"%s","productId":"%s","sku":"E2E-1","trackingMode":"QUANTITY","quantity":%d}],
                 "recipientCountry":"DE","createdAt":"2026-12-02T10:00:00.000Z"}"""
                .formatted(order, seller, UUID.randomUUID(), product, quantity));
    }

    private void send(String topic, String type, UUID key, String data) {
        kafka.send(topic, key.toString(), """
                {"specversion":"1.0","id":"%s","source":"/test","type":"%s","subject":"%s",
                 "time":"2026-12-01T10:00:00.000Z","datacontenttype":"application/json","sellerid":"%s","data":%s}
                """.formatted(UUID.randomUUID(), type, key, seller, data)).join();
    }
}
