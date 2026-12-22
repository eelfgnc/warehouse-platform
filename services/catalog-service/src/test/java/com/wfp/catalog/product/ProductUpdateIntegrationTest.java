package com.wfp.catalog.product;

import static com.wfp.catalog.product.ProductTestSupport.VALID_EAN13;
import static com.wfp.catalog.product.ProductTestSupport.adminToken;
import static com.wfp.catalog.product.ProductTestSupport.body;
import static com.wfp.catalog.product.ProductTestSupport.sellerToken;
import static com.wfp.catalog.product.ProductTestSupport.staffToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.catalog.common.security.Roles;
import com.wfp.catalog.support.IntegrationTestBase;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** UC-CATALOG-003 (update a product). Test names cite the acceptance criterion (AC), alternative (A) or error flow (E). */
class ProductUpdateIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    UUID seller;
    String token;
    String sku;
    UUID id;

    @BeforeEach
    void createProduct() throws Exception {
        seller = UUID.randomUUID();
        token = sellerToken(seller);
        sku = uniqueSku();
        id = ProductTestSupport.createProduct(mvc, json, token, body(sku));
    }

    private static String uniqueSku() {
        return "Sku-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String withVersion(String body, long version) {
        return body.replace("}", ",\"version\":" + version + "}");
    }

    private ResultActions update(String callerToken, UUID productId, String content) throws Exception {
        return mvc.perform(put("/api/v1/products/" + productId).header(HttpHeaders.AUTHORIZATION, callerToken)
                .contentType(MediaType.APPLICATION_JSON).content(content));
    }

    /** Data of the events and audit entries written after the creation of the product. */
    private List<JsonNode> written(String eventType) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? AND event_type = ? ORDER BY seq")
                .params(id.toString(), eventType).query(String.class).list().stream()
                .map(p -> json.readTree(p).path("data"))
                .filter(d -> !d.path("action").asString("").equals("PRODUCT_CREATED")).toList();
    }

    private void assertNothingWritten() {
        assertThat(written("catalog.ProductUpdated.v1")).isEmpty();
        assertThat(written("audit.AuditRecorded.v1")).isEmpty();
        assertThat(jdbc.sql("SELECT version FROM product WHERE id = ?").param(id).query(Long.class).single()).isZero();
    }

    private void lockTrackingMode() {
        jdbc.sql("UPDATE product SET tracking_mode_locked = true, tracking_mode_locked_at = now() WHERE id = ?")
                .param(id).update();
    }

    @Test
    void ac1_changingSkuAndName_incrementsVersion_writesOneEventAndOneAuditEntry() throws Exception {
        String newSku = uniqueSku();

        update(token, id, withVersion(body(" " + newSku + " ", "Tea Mug"), 0))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sku").value(newSku))
                .andExpect(jsonPath("$.name").value("Tea Mug"))
                .andExpect(jsonPath("$.version").value(1));

        List<JsonNode> events = written("catalog.ProductUpdated.v1");
        assertThat(events).hasSize(1);
        JsonNode event = events.getFirst();
        assertThat(event.path("changedFields").toString()).isEqualTo("[\"sku\",\"name\"]");
        assertThat(event.path("productId").asString()).isEqualTo(id.toString());
        assertThat(event.path("sku").asString()).isEqualTo(newSku);
        assertThat(event.path("version").asInt()).as("BR-6: the API version").isEqualTo(1);
        assertThat(event.path("occurredAt").asString()).endsWith("Z");
        assertThat(event.has("description")).isFalse();

        List<JsonNode> audits = written("audit.AuditRecorded.v1");
        assertThat(audits).hasSize(1);
        JsonNode audit = audits.getFirst();
        assertThat(audit.path("action").asString()).isEqualTo("PRODUCT_UPDATED");
        assertThat(audit.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(audit.path("details").propertyNames()).containsExactlyInAnyOrder("sku", "name");
        assertThat(audit.path("details").path("sku").path("old").asString()).isEqualTo(sku);
        assertThat(audit.path("details").path("sku").path("new").asString()).isEqualTo(newSku);
        assertThat(jdbc.sql("SELECT count(*) FROM product WHERE id = ? AND updated_by IS NOT NULL AND updated_at >= created_at")
                .param(id).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void ac2_a1_withoutAnyChange_returns200AndWritesNothing() throws Exception {
        update(token, id, withVersion(body(sku), 0)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(0));
        assertNothingWritten();
    }

    @Test
    void ac3_a2_inactiveProductCanBeUpdatedAndStaysInactive() throws Exception {
        jdbc.sql("UPDATE product SET active = false, deactivated_at = now() WHERE id = ?").param(id).update();

        update(token, id, withVersion(body(sku, "Renamed"), 0)).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Renamed"))
                .andExpect(jsonPath("$.active").value(false));
    }

    @Test
    void ac4_e3_lockedProduct_trackingModeChangeIs422_a3_otherFieldsStayEditable() throws Exception {
        lockTrackingMode();

        update(token, id, withVersion(body(sku, "Renamed").replace("QUANTITY", "SERIALIZED"), 0))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("TRACKING_MODE_LOCKED"));
        assertNothingWritten();

        update(token, id, withVersion(body(uniqueSku(), "Renamed"), 0)).andExpect(status().isOk())
                .andExpect(jsonPath("$.trackingModeLocked").value(true))
                .andExpect(jsonPath("$.name").value("Renamed"));
    }

    @Test
    void br2_trackingModeCanBeChangedWhileUnlocked() throws Exception {
        update(token, id, withVersion(body(sku).replace("QUANTITY", "SERIALIZED"), 0)).andExpect(status().isOk())
                .andExpect(jsonPath("$.trackingMode").value("SERIALIZED"));
        assertThat(written("catalog.ProductUpdated.v1").getFirst().path("changedFields").toString())
                .isEqualTo("[\"trackingMode\"]");
    }

    @Test
    void ac5_e4_skuOfAnotherOwnProductInAnyCase_returns409_a4_caseOnlyChangeIsAllowed() throws Exception {
        String other = uniqueSku();
        ProductTestSupport.createProduct(mvc, json, token, body(other));

        update(token, id, withVersion(body(other.toUpperCase()), 0)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_SKU"));
        assertNothingWritten();

        update(token, id, withVersion(body(sku.toUpperCase()), 0)).andExpect(status().isOk())
                .andExpect(jsonPath("$.sku").value(sku.toUpperCase()));
    }

    @Test
    void br4_skuOfAnotherSellerIsAllowed() throws Exception {
        String other = uniqueSku();
        ProductTestSupport.createProduct(mvc, json, sellerToken(UUID.randomUUID()), body(other));
        update(token, id, withVersion(body(other), 0)).andExpect(status().isOk());
    }

    @Test
    void ac6_e2_staleVersion_returns409() throws Exception {
        update(token, id, withVersion(body(sku, "First"), 0)).andExpect(status().isOk());

        update(token, id, withVersion(body(sku, "Second"), 0)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        assertThat(written("catalog.ProductUpdated.v1")).hasSize(1);
    }

    @Test
    void ac6_parallelUpdatesWithTheSameVersion_onlyOneWins() throws Exception {
        int callers = 6;
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(callers)) {
            var results = java.util.stream.IntStream.range(0, callers).mapToObj(i -> pool.submit(() -> {
                start.await();
                return update(token, id, withVersion(body(sku, "Name " + i), 0)).andReturn().getResponse().getStatus();
            })).toList();
            start.countDown();
            var statuses = new java.util.ArrayList<Integer>();
            for (var r : results) {
                statuses.add(r.get());
            }
            assertThat(statuses).containsOnlyOnce(200).allMatch(s -> s == 200 || s == 409);
        }
        assertThat(written("catalog.ProductUpdated.v1")).hasSize(1);
        assertThat(written("audit.AuditRecorded.v1")).hasSize(1);
    }

    @Test
    void ac7_e1_anotherSellersOrUnknownProduct_returns404_invalidIdReturns400() throws Exception {
        String request = withVersion(body(sku, "Stolen"), 0);
        update(sellerToken(UUID.randomUUID()), id, request).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        update(token, UUID.randomUUID(), request).andExpect(status().isNotFound());
        mvc.perform(put("/api/v1/products/not-a-uuid").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertNothingWritten();
    }

    @Test
    void e5_invalidFields_return422_wrongTypesReturn400() throws Exception {
        update(token, id, body(sku)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("version"));
        update(token, id, withVersion(body(" ", "x"), 0)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("sku"));
        update(token, id, withVersion(body(sku).replace("350", "0"), 0)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("weightGrams"));
        update(token, id, withVersion(body(sku).replace("}", ",\"sellerId\":\"" + UUID.randomUUID() + "\"}"), 0))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.errors[0].field").value("sellerId"));
        update(token, id, body(sku).replace("}", ",\"version\":\"0\"}")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        assertNothingWritten();
    }

    @Test
    void br5_omittedOptionalFieldsAreCleared() throws Exception {
        update(token, id, withVersion(body(sku)
                .replace("}", ",\"description\":\"Ceramic\",\"barcode\":\"" + VALID_EAN13 + "\"}"), 0))
                .andExpect(status().isOk()).andExpect(jsonPath("$.barcode").value(VALID_EAN13));

        update(token, id, withVersion(body(sku), 1)).andExpect(status().isOk())
                .andExpect(jsonPath("$.barcode").doesNotExist())
                .andExpect(jsonPath("$.description").doesNotExist())
                .andExpect(jsonPath("$.version").value(2));
        assertThat(written("catalog.ProductUpdated.v1").getLast().path("changedFields").toString())
                .isEqualTo("[\"description\",\"barcode\"]");
        // a side that is not set is left out of the audit details
        assertThat(written("audit.AuditRecorded.v1").getLast().path("details")).isEqualTo(json.readTree(
                "{\"description\":{\"old\":\"Ceramic\"},\"barcode\":{\"old\":\"" + VALID_EAN13 + "\"}}"));
    }

    @Test
    void ac5_e4_parallelUpdatesToTheSameNewSku_onlyOneWins() throws Exception {
        String newSku = uniqueSku();
        var ids = new java.util.ArrayList<>(List.of(id));
        for (int i = 0; i < 4; i++) {
            ids.add(ProductTestSupport.createProduct(mvc, json, token, body(uniqueSku())));
        }
        var start = new CountDownLatch(1);
        var statuses = new java.util.ArrayList<Integer>();
        try (var pool = Executors.newFixedThreadPool(ids.size())) {
            var results = ids.stream().map(product -> pool.submit(() -> {
                start.await();
                var response = update(token, product, withVersion(body(newSku), 0)).andReturn().getResponse();
                if (response.getStatus() == 409) {
                    assertThat(response.getContentAsString()).contains("DUPLICATE_SKU");
                }
                return response.getStatus();
            })).toList();
            start.countDown();
            for (var r : results) {
                statuses.add(r.get());
            }
        }
        assertThat(statuses).containsOnlyOnce(200).allMatch(s -> s == 200 || s == 409);
        assertThat(jdbc.sql("SELECT count(*) FROM product WHERE seller_id = ? AND sku = ?").params(seller, newSku)
                .query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void e6_nonSellersGet403_missingTokenGets401() throws Exception {
        String request = withVersion(body(sku, "Renamed"), 0);
        for (String other : List.of(adminToken(), staffToken(Roles.WAREHOUSE_MANAGER), staffToken(Roles.WAREHOUSE_WORKER))) {
            update(other, id, request).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        mvc.perform(put("/api/v1/products/" + id).contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertNothingWritten();
    }
}
