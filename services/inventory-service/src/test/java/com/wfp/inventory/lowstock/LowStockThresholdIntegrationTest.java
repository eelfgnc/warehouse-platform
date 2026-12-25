package com.wfp.inventory.lowstock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inventory.support.SellerViewTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** UC-INVENTORY-004: the threshold endpoints, their events and audit entries. */
class LowStockThresholdIntegrationTest extends SellerViewTestBase {

    private static final String LIST = "/api/v1/low-stock-thresholds";
    private static final String ONE = LIST + "/{productId}";
    private static final String SUMMARIES = "/api/v1/stock-summaries";
    private static final String SUMMARY = SUMMARIES + "/{productId}";

    /** Criterion 1, BR-4 and A2: fires at once, with the exact fields of events.md. */
    @Test
    void aThresholdAboveTheTotalIsDetectedImmediately() throws Exception {
        UUID product = stocked("T-1", 3);

        JsonNode response = set(product, "{\"threshold\":5}");

        assertThat(response.path("alertState").asString()).isEqualTo("LOW");
        assertThat(response.path("sku").asString()).isEqualTo("T-1");
        assertThat(response.path("threshold").asInt()).isEqualTo(5);
        assertThat(response.path("version").asInt()).isZero();
        assertThat(response.path("lastDetectedAt").asString()).endsWith("Z");
        assertThat(response.path("lastResolvedAt").isMissingNode() || response.path("lastResolvedAt").isNull())
                .isTrue();
        assertThat(types(product)).containsExactly("inventory.LowStockDetected.v1");
        JsonNode event = stockEvents(product).getFirst();
        assertThat(event.path("subject").asString()).isEqualTo(product.toString());
        assertThat(event.path("sellerid").asString()).isEqualTo(seller.toString());
        JsonNode data = event.path("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder("sellerId", "productId", "sku", "totalAvailable",
                "threshold", "detectedAt");
        assertThat(data.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(data.path("productId").asString()).isEqualTo(product.toString());
        assertThat(data.path("sku").asString()).isEqualTo("T-1");
        assertThat(data.path("totalAvailable").asInt()).isEqualTo(3);
        assertThat(data.path("threshold").asInt()).isEqualTo(5);
    }

    /** Criterion 2 and A4: no crossing, no stock event; the audit entry is written all the same. */
    @Test
    void aThresholdAtOrBelowTheTotalIsOk() throws Exception {
        UUID product = stocked("T-2", 10);

        assertThat(set(product, "{\"threshold\":10}").path("alertState").asString()).isEqualTo("OK");
        assertThat(set(product, "{\"threshold\":5,\"version\":0}").path("alertState").asString()).isEqualTo("OK");

        assertThat(types(product)).isEmpty();
        assertThat(audits(product)).hasSize(2);
    }

    /** Raising above the total detects (BR-4), lowering to it resolves (A3, BR-3), and no alert repeats. */
    @Test
    void raisingAndLoweringCrossOnce() throws Exception {
        UUID product = stocked("T-3", 5);
        set(product, "{\"threshold\":2}");

        set(product, "{\"threshold\":8,\"version\":0}");
        set(product, "{\"threshold\":9,\"version\":1}");
        JsonNode lowered = set(product, "{\"threshold\":5,\"version\":2}");

        assertThat(lowered.path("alertState").asString()).isEqualTo("OK");
        assertThat(lowered.path("version").asInt()).isEqualTo(3);
        assertThat(lowered.path("lastDetectedAt").asString()).isNotEmpty();
        assertThat(lowered.path("lastResolvedAt").asString()).isNotEmpty();
        assertThat(types(product)).containsExactly("inventory.LowStockDetected.v1", "inventory.LowStockResolved.v1");
        JsonNode resolved = stockEvents(product).get(1).path("data");
        assertThat(resolved.propertyNames()).containsExactlyInAnyOrder("sellerId", "productId", "sku",
                "totalAvailable", "threshold", "resolvedAt");
        assertThat(resolved.path("threshold").asInt()).isEqualTo(5);
        assertThat(resolved.path("totalAvailable").asInt()).isEqualTo(5);
    }

    /**
     * The stock summary (one product and list) carries the version the next change needs, exactly as long as a
     * threshold exists (UC-INVENTORY-001, UC-INVENTORY-004 E6).
     */
    @Test
    void theStockSummaryCarriesTheVersionForTheNextChange() throws Exception {
        UUID product = stocked("V-1", 3);
        assertThresholdFields(product, false);

        set(product, "{\"threshold\":5}");
        set(product, "{\"threshold\":6,\"version\":0}");

        assertThresholdFields(product, true);
        long version = body(sellerToken(), SUMMARY, product).path("thresholdVersion").asLong();
        assertThat(version).isEqualTo(1);
        assertThat(body(sellerToken(), SUMMARIES).path("content").get(0).path("thresholdVersion").asLong())
                .isEqualTo(version);
        assertThat(set(product, "{\"threshold\":2,\"version\":" + version + "}").path("version").asLong())
                .isEqualTo(2);

        remove(sellerToken(), product).andExpect(status().isNoContent());
        assertThresholdFields(product, false);
    }

    private void assertThresholdFields(UUID product, boolean present) throws Exception {
        for (JsonNode entry : List.of(body(sellerToken(), SUMMARY, product),
                body(sellerToken(), SUMMARIES).path("content").get(0))) {
            assertThat(entry.has("threshold")).isEqualTo(present);
            assertThat(entry.has("thresholdVersion")).isEqualTo(present);
        }
    }

    /** Criterion 3: deleting a LOW threshold resolves without a threshold, deleting an OK one publishes nothing. */
    @Test
    void removingAThresholdResolvesOnlyALowOne() throws Exception {
        UUID low = stocked("D-1", 1);
        UUID ok = stocked("D-2", 9);
        set(low, "{\"threshold\":3}");
        set(ok, "{\"threshold\":3}");

        remove(sellerToken(), low).andExpect(status().isNoContent());
        remove(sellerToken(), ok).andExpect(status().isNoContent());

        assertThat(types(low)).containsExactly("inventory.LowStockDetected.v1", "inventory.LowStockResolved.v1");
        JsonNode resolved = stockEvents(low).get(1).path("data");
        assertThat(resolved.propertyNames()).containsExactlyInAnyOrder("sellerId", "productId", "sku",
                "totalAvailable", "resolvedAt");
        assertThat(resolved.path("totalAvailable").asInt()).isEqualTo(1);
        assertThat(types(ok)).isEmpty();
        assertThat(body(sellerToken(), LIST).path("content")).isEmpty();
        remove(sellerToken(), ok).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND")); // E4
    }

    /** After a removal a new threshold starts from OK and alerts again. */
    @Test
    void aNewThresholdAfterARemovalAlertsAgain() throws Exception {
        UUID product = stocked("D-3", 1);
        set(product, "{\"threshold\":3}");
        remove(sellerToken(), product).andExpect(status().isNoContent());

        assertThat(set(product, "{\"threshold\":3}").path("version").asInt()).isZero();

        assertThat(types(product)).containsExactly("inventory.LowStockDetected.v1",
                "inventory.LowStockResolved.v1", "inventory.LowStockDetected.v1");
    }

    /** Criterion 4: audit of every change with old and new value; an unchanged PUT writes nothing (A6, TL-7). */
    @Test
    void changesAreAuditedAndAnUnchangedPutIsNot() throws Exception {
        UUID product = stocked("A-1", 9);
        set(product, "{\"threshold\":3}");

        JsonNode same = set(product, "{\"threshold\":3,\"version\":0}");
        set(product, "{\"threshold\":4,\"version\":0}");
        remove(sellerToken(), product).andExpect(status().isNoContent());

        assertThat(same.path("version").asInt()).isZero();
        List<JsonNode> audits = audits(product);
        assertThat(audits).hasSize(3).allSatisfy(audit -> {
            JsonNode data = audit.path("data");
            assertThat(data.path("action").asString()).isEqualTo("LOW_STOCK_THRESHOLD_CHANGED");
            assertThat(data.path("resourceType").asString()).isEqualTo("LOW_STOCK_THRESHOLD");
            assertThat(data.path("resourceId").asString()).isEqualTo(product.toString());
            assertThat(data.path("sellerId").asString()).isEqualTo(seller.toString());
            assertThat(data.has("warehouseId")).isFalse();
            assertThat(data.path("details").path("sku").asString()).isEqualTo("A-1");
        });
        assertThat(details(audits.get(0))).containsExactlyInAnyOrder("sku", "newThreshold");
        assertThat(details(audits.get(1))).containsExactlyInAnyOrder("sku", "oldThreshold", "newThreshold");
        assertThat(audits.get(1).path("data").path("details").path("oldThreshold").asInt()).isEqualTo(3);
        assertThat(details(audits.get(2))).containsExactlyInAnyOrder("sku", "oldThreshold");
    }

    /** Criterion 5, BR-6 and TL-20; a product without any totals row counts as zero. */
    @Test
    void anInactiveProductWithoutStockAcceptsAThreshold() throws Exception {
        UUID product = product(seller, "I-1", "Old mug", "QUANTITY", false);

        assertThat(set(product, "{\"threshold\":1}").path("alertState").asString()).isEqualTo("LOW");

        assertThat(stockEvents(product).getFirst().path("data").path("totalAvailable").asInt()).isZero();
        remove(sellerToken(), product).andExpect(status().isNoContent());
    }

    /** Criterion 6, E5: 422 for a missing or too small number, 400 for a wrong type (TL-1). */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"threshold\":0}|422|VALIDATION_FAILED",
            "{\"threshold\":-1}|422|VALIDATION_FAILED",
            "{}|422|VALIDATION_FAILED",
            "{\"threshold\":null}|422|VALIDATION_FAILED",
            "{\"threshold\":1.5}|400|MALFORMED_REQUEST",
            "{\"threshold\":\"5\"}|400|MALFORMED_REQUEST",
            "{\"threshold\":3000000000}|400|MALFORMED_REQUEST"})
    void anInvalidThresholdIsRejected(String body, int status, String code) throws Exception {
        UUID product = stocked("V-1", 1);

        send(sellerToken(), product, body).andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));

        assertThat(body(sellerToken(), LIST).path("content")).isEmpty();
        assertThat(types(product)).isEmpty();
    }

    /** Criterion 6 and E6. */
    @Test
    void aChangeNeedsTheCurrentVersion() throws Exception {
        UUID product = stocked("V-2", 9);
        set(product, "{\"threshold\":3}");

        send(sellerToken(), product, "{\"threshold\":4}").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("version"));
        for (String body : List.of("{\"threshold\":4,\"version\":1}", "{\"threshold\":3,\"version\":1}")) {
            send(sellerToken(), product, body).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        }
        assertThat(body(sellerToken(), LIST).path("content").get(0).path("threshold").asInt()).isEqualTo(3);
    }

    /** Two first PUTs at once: one creates, the other finds a threshold and has no version. One alert. */
    @Test
    void twoFirstPutsAtOnceCreateOneThresholdAndOneAlert() throws Exception {
        UUID product = stocked("V-3", 0);
        var start = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(4)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                results.add(threads.submit(() -> {
                    start.await();
                    return send(sellerToken(), product, "{\"threshold\":2}").andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (var result : results) {
                statuses.add(result.get(60, TimeUnit.SECONDS));
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 422, 422, 422);
        }
        assertThat(types(product)).containsExactly("inventory.LowStockDetected.v1");
    }

    /** Criterion 7, E3 and BR-1: nothing is written for a product that is not the seller's. */
    @Test
    void anotherSellersOrAnUnknownProductIsNotFound() throws Exception {
        UUID other = UUID.randomUUID();
        UUID foreign = product(other, "F-1", "Mug", "QUANTITY", true);
        threshold(foreign, other, 3, "LOW");
        UUID unstocked = product(other, "F-2", "Mug", "QUANTITY", true);

        for (UUID product : List.of(foreign, unstocked, UUID.randomUUID())) {
            send(sellerToken(), product, "{\"threshold\":1}").andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
            remove(sellerToken(), product).andExpect(status().isNotFound());
        }
        assertThat(jdbc.sql("SELECT count(*) FROM product_stock WHERE product_id = ?").param(unstocked)
                .query(Integer.class).single()).isZero();
        assertThat(body(sellerToken(), LIST + "?sellerId={id}", other).path("content")).isEmpty();
    }

    /** Main flow 1, BR-7 and A5. */
    @Test
    void listsOwnThresholdsSortedAndPagedAndAnAdminMayFilter() throws Exception {
        UUID second = stocked("b-2", 9);
        UUID first = stocked("A-1", 0);
        set(second, "{\"threshold\":1}");
        set(first, "{\"threshold\":1}");

        assertThat(values(body(sellerToken(), LIST), "sku")).containsExactly("A-1", "b-2");
        assertThat(values(body(sellerToken(), LIST + "?sort=createdAt,asc"), "sku")).containsExactly("b-2", "A-1");
        assertThat(values(body(sellerToken(), LIST + "?sort=sku,desc"), "sku")).containsExactly("b-2", "A-1");
        assertThat(values(body(sellerToken(), LIST + "?sort=alertState"), "sku")).containsExactly("A-1", "b-2");
        JsonNode page = body(sellerToken(), LIST + "?sort=sku&size=1&page=1");
        assertThat(values(page, "sku")).containsExactly("b-2");
        assertThat(page.path("page").path("totalElements").asInt()).isEqualTo(2);
        String admin = token(List.of("ADMIN"), null);
        assertThat(values(body(admin, LIST + "?sellerId={id}&sort=sku", seller), "sku")).containsExactly("A-1", "b-2");
        assertThat(body(admin, LIST).path("page").path("totalElements").asInt()).isGreaterThanOrEqualTo(2);
        for (String query : List.of("?sort=threshold", "?size=101", "?page=-1")) {
            call(sellerToken(), LIST + query).andExpect(status().isBadRequest());
        }
        call(admin, LIST + "?sellerId=1").andExpect(status().isBadRequest());
    }

    /** The stock summaries show the threshold and the alert state (UC-INVENTORY-001). */
    @Test
    void theStockSummaryShowsThresholdAndLowStock() throws Exception {
        UUID product = stocked("S-1", 2);
        set(product, "{\"threshold\":3}");

        JsonNode summary = body(sellerToken(), "/api/v1/stock-summaries/{id}", product);

        assertThat(summary.path("threshold").asInt()).isEqualTo(3);
        assertThat(summary.path("lowStock").asBoolean()).isTrue();
        assertThat(values(body(sellerToken(), "/api/v1/stock-summaries?lowStock=true"), "sku"))
                .containsExactly("S-1");
    }

    /** Criterion 9 and E2: staff nothing, an admin reads only. */
    @ParameterizedTest
    @ValueSource(strings = {"WAREHOUSE_WORKER", "WAREHOUSE_MANAGER", "SERVICE", "ADMIN"})
    void otherRolesCannotWrite(String role) throws Exception {
        String token = token(List.of(role), null);
        UUID product = UUID.randomUUID();

        send(token, product, "{\"threshold\":1}").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        remove(token, product).andExpect(status().isForbidden());
        call(token, LIST).andExpect(role.equals("ADMIN") ? status().isOk() : status().isForbidden());
    }

    @Test
    void aRequestWithoutTokenIsUnauthenticated() throws Exception {
        UUID product = UUID.randomUUID();

        send("", product, "{\"threshold\":1}").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        remove("", product).andExpect(status().isUnauthorized());
        call("", LIST).andExpect(status().isUnauthorized());
    }

    private UUID stocked(String sku, int available) {
        UUID product = product(sku);
        totals(product, seller, available, 0, 0, "2026-12-01T00:00:00Z");
        return product;
    }

    private ResultActions send(String authorization, UUID product, String body) throws Exception {
        return mvc.perform(put(ONE, product).header("Authorization", authorization)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions remove(String authorization, UUID product) throws Exception {
        return mvc.perform(delete(ONE, product).header("Authorization", authorization));
    }

    private JsonNode set(UUID product, String body) throws Exception {
        var response = send(sellerToken(), product, body).andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsString());
    }

    private List<JsonNode> outbox(String topic, UUID product) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE topic = ? AND message_key = ? ORDER BY seq")
                .params(topic, product.toString()).query(String.class).list().stream().map(json::readTree).toList();
    }

    private List<JsonNode> stockEvents(UUID product) {
        return outbox("inventory.stock.events", product);
    }

    private List<String> types(UUID product) {
        return stockEvents(product).stream().map(event -> event.path("type").asString()).toList();
    }

    private List<JsonNode> audits(UUID product) {
        return outbox("audit.events", product);
    }

    private static List<String> details(JsonNode audit) {
        return List.copyOf(audit.path("data").path("details").propertyNames());
    }
}
