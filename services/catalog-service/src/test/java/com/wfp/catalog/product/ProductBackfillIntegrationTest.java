package com.wfp.catalog.product;

import static com.wfp.catalog.product.ProductTestSupport.adminToken;
import static com.wfp.catalog.product.ProductTestSupport.body;
import static com.wfp.catalog.product.ProductTestSupport.sellerToken;
import static com.wfp.catalog.product.ProductTestSupport.staffToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.catalog.common.security.Roles;
import com.wfp.catalog.support.IntegrationTestBase;
import com.wfp.catalog.support.TestTokens;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** UC-CATALOG-006 (snapshots for backfill). Other test classes share the database, so assertions look at own products. */
class ProductBackfillIntegrationTest extends IntegrationTestBase {

    private static final String PATH = "/internal/v1/products";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @Autowired ProductService service;
    @Autowired TransactionTemplate tx;

    private static String serviceToken() {
        return "Bearer " + TestTokens.token(UUID.randomUUID().toString(), List.of(Roles.SERVICE), null, null);
    }

    private ResultActions request(String token, String... params) throws Exception {
        var request = get(PATH).header(HttpHeaders.AUTHORIZATION, token);
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return mvc.perform(request);
    }

    /** All snapshots from {@code updatedFrom} on, read page by page. */
    private List<JsonNode> readAll(Instant updatedFrom, int size) throws Exception {
        List<JsonNode> all = new ArrayList<>();
        for (int page = 0; ; page++) {
            JsonNode response = json.readTree(request(serviceToken(), "updatedFrom", updatedFrom.toString(),
                    "page", String.valueOf(page), "size", String.valueOf(size))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            response.path("content").forEach(all::add);
            if (page + 1 >= response.path("page").path("totalPages").asInt()) {
                return all;
            }
        }
    }

    private UUID product(UUID seller, Instant updatedAt) throws Exception {
        UUID id = ProductTestSupport.createProduct(mvc, json, sellerToken(seller),
                body("B-" + UUID.randomUUID().toString().substring(0, 8)));
        jdbc.sql("UPDATE product SET updated_at = ? WHERE id = ?")
                .params(java.sql.Timestamp.from(updatedAt), id).update();
        return id;
    }

    private static List<UUID> ids(List<JsonNode> items) {
        return items.stream().map(i -> UUID.fromString(i.path("productId").asString())).toList();
    }

    /** An own time range in the far future, so products of other tests are not in the result. */
    private static Instant futureBase() {
        return Instant.parse("2100-01-01T00:00:00Z").plusSeconds(3600L * (System.nanoTime() % 1_000_000));
    }

    @Test
    void ac1_serviceGetsProductsOfAllSellersOrderedByUpdatedAtThenId_everyProductOnce() throws Exception {
        Instant base = futureBase();
        List<UUID> sameTime = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            sameTime.add(product(UUID.randomUUID(), base.plusSeconds(10)));
        }
        UUID last = product(UUID.randomUUID(), base.plusSeconds(20));
        UUID first = product(UUID.randomUUID(), base);
        // PostgreSQL orders UUIDs by their bytes, like their text form
        sameTime.sort(Comparator.comparing(UUID::toString));
        List<UUID> expected = new ArrayList<>(List.of(first));
        expected.addAll(sameTime);
        expected.add(last);

        List<UUID> own = new ArrayList<>(ids(readAll(base, 2)));
        own.retainAll(expected);

        assertThat(own).containsExactlyElementsOf(expected);
    }

    @Test
    void ac2_updatedFromIsInclusive() throws Exception {
        Instant base = futureBase();
        UUID before = product(UUID.randomUUID(), base.minusMillis(1));
        UUID exactly = product(UUID.randomUUID(), base);

        assertThat(ids(readAll(base, 100))).contains(exactly).doesNotContain(before);
    }

    @Test
    void ac2_productChangedByTheTrackingModeLockIsIncluded() throws Exception {
        UUID seller = UUID.randomUUID();
        UUID id = product(seller, Instant.parse("2020-01-01T00:00:00Z"));
        Instant from = Instant.now().minusSeconds(5);
        assertThat(ids(readAll(from, 100))).doesNotContain(id);

        tx.executeWithoutResult(s -> service.lockTrackingModes(new InboundShipmentSubmitted(UUID.randomUUID(), seller,
                List.of(new InboundShipmentSubmitted.Line(id, TrackingMode.QUANTITY)))));

        JsonNode item = readAll(from, 100).stream()
                .filter(i -> i.path("productId").asString().equals(id.toString())).findFirst().orElseThrow();
        assertThat(item.path("trackingModeLocked").asBoolean()).isTrue();
        assertThat(item.path("version").asLong()).isEqualTo(1);
    }

    @Test
    void ac3_itemHasExactlyTheSnapshotFieldsPlusUpdatedAt() throws Exception {
        Instant base = futureBase();
        UUID seller = UUID.randomUUID();
        UUID id = product(seller, base);
        jdbc.sql("UPDATE product SET barcode = '4006381333931', description = 'secret' WHERE id = ?").param(id).update();

        JsonNode item = readAll(base, 100).stream()
                .filter(i -> i.path("productId").asString().equals(id.toString())).findFirst().orElseThrow();

        assertThat(item.propertyNames()).containsExactlyInAnyOrder("productId", "sellerId", "sku", "name", "barcode",
                "trackingMode", "active", "trackingModeLocked", "weightGrams", "lengthMm", "widthMm", "heightMm",
                "version", "updatedAt");
        assertThat(item.path("sellerId").asString()).isEqualTo(seller.toString());
        assertThat(Instant.parse(item.path("updatedAt").asString())).isEqualTo(base);
    }

    @Test
    void a1_withoutUpdatedFrom_returnsAPageOfAllProducts() throws Exception {
        product(UUID.randomUUID(), futureBase());
        request(serviceToken(), "size", "1").andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.page.size").value(1));
    }

    @Test
    void ac5_e1_e2_onlyServiceTokens() throws Exception {
        for (String token : List.of(sellerToken(UUID.randomUUID()), staffToken(Roles.WAREHOUSE_WORKER),
                staffToken(Roles.WAREHOUSE_MANAGER), adminToken())) {
            request(token).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"updatedFrom=yesterday", "updatedFrom=2026-12-01", "updatedFrom=+20000-01-01T00:00:00Z",
            "updatedFrom=-1000-01-01T00:00:00Z", "page=-1", "page=21474837", "size=0", "size=101", "size=x"})
    void e3_invalidParameters_return400(String parameter) throws Exception {
        String[] parts = parameter.split("=");
        request(serviceToken(), parts[0], parts[1]).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }
}
