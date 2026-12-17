package com.wfp.catalog.product;

import static com.wfp.catalog.product.ProductTestSupport.VALID_EAN13;
import static com.wfp.catalog.product.ProductTestSupport.adminToken;
import static com.wfp.catalog.product.ProductTestSupport.sellerToken;
import static com.wfp.catalog.product.ProductTestSupport.staffToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.catalog.common.security.Roles;
import com.wfp.catalog.support.IntegrationTestBase;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** UC-CATALOG-002 (list and view products). Each test uses its own seller(s), so tests do not disturb each other. */
class ProductListIntegrationTest extends IntegrationTestBase {

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    private MockHttpServletRequestBuilder list(String token, String query) {
        return get(java.net.URI.create("/api/v1/products" + (query.isEmpty() ? "" : "?" + query))).header(HttpHeaders.AUTHORIZATION, token);
    }

    private UUID seed(UUID seller, String sku, String name) throws Exception {
        return ProductTestSupport.createProduct(mvc, json, sellerToken(seller), ProductTestSupport.body(sku, name));
    }

    private void times(UUID id, int createdOffsetSeconds, int updatedOffsetSeconds) {
        jdbc.sql("UPDATE product SET created_at = ?, updated_at = ? WHERE id = ?")
                .params(Timestamp.from(T0.plusSeconds(createdOffsetSeconds)),
                        Timestamp.from(T0.plusSeconds(updatedOffsetSeconds)), id).update();
    }

    private JsonNode page(String token, String query) throws Exception {
        String body = mvc.perform(list(token, query)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }

    private static List<String> skus(JsonNode page) {
        List<String> result = new ArrayList<>();
        page.path("content").forEach(p -> result.add(p.path("sku").asString()));
        return result;
    }

    @Test
    void ac1_sellerListContainsOnlyOwnProducts_evenIfAnotherSellersIdIsPassed() throws Exception {
        UUID mine = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        seed(mine, "OWN-1", "Mine");
        seed(other, "OTHER-1", "Not mine");

        assertThat(skus(page(sellerToken(mine), ""))).containsExactly("OWN-1");
        assertThat(skus(page(sellerToken(mine), "sellerId=" + other))).containsExactly("OWN-1");
        // not even a malformed sellerId is an error for a seller: it is ignored
        assertThat(skus(page(sellerToken(mine), "sellerId=whatever"))).containsExactly("OWN-1");
    }

    @Test
    void ac2_sellerRequestingAnotherSellersProduct_gets404_unknownIdAlso() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID id = seed(owner, "A-1", "Owned");

        mvc.perform(get("/api/v1/products/" + id).header(HttpHeaders.AUTHORIZATION, sellerToken(UUID.randomUUID())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(get("/api/v1/products/" + UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, sellerToken(owner)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/products/" + id).header(HttpHeaders.AUTHORIZATION, sellerToken(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.sku").value("A-1"))
                .andExpect(jsonPath("$.updatedAt").exists())
                .andExpect(jsonPath("$.warehouseId").doesNotExist());
    }

    @Test
    void ac3_staffListAllProductsAndFilterBySellerId() throws Exception {
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        String prefix = "STAFF-" + UUID.randomUUID().toString().substring(0, 6);
        seed(s1, prefix + "-1", "One");
        seed(s2, prefix + "-2", "Two");

        for (String token : List.of(adminToken(), staffToken(Roles.WAREHOUSE_WORKER), staffToken(Roles.WAREHOUSE_MANAGER))) {
            assertThat(skus(page(token, "q=" + prefix))).containsExactlyInAnyOrder(prefix + "-1", prefix + "-2");
            assertThat(skus(page(token, "q=" + prefix + "&sellerId=" + s2))).containsExactly(prefix + "-2");
        }
        UUID id = seed(s1, prefix + "-3", "Three");
        mvc.perform(get("/api/v1/products/" + id).header(HttpHeaders.AUTHORIZATION, staffToken(Roles.WAREHOUSE_WORKER)))
                .andExpect(status().isOk());
    }

    @Test
    void ac4_qMatchesSkuOrNameSubstringsCaseInsensitively_andAnExactBarcode() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        seed(seller, "MUG-RED", "Coffee cup");
        seed(seller, "PLATE-1", "Blue MUGSHOT plate");
        seed(seller, "SPOON-1", "Spoon");
        ProductTestSupport.createProduct(mvc, json, token, ProductTestSupport.body("BARCODED-1", "Thing")
                .replace("}", ",\"barcode\":\"" + VALID_EAN13 + "\"}"));

        assertThat(skus(page(token, "q=mug"))).containsExactlyInAnyOrder("MUG-RED", "PLATE-1");
        assertThat(skus(page(token, "q=MuG-r"))).containsExactly("MUG-RED");
        assertThat(skus(page(token, "q=coffee%20CUP"))).containsExactly("MUG-RED");
        assertThat(skus(page(token, "q=" + VALID_EAN13))).containsExactly("BARCODED-1");
        assertThat(skus(page(token, "q=" + VALID_EAN13.substring(0, 6)))).isEmpty(); // barcode is exact only
    }

    @Test
    void ac4_qTreatsLikeWildcardsLiterally() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        seed(seller, "A_B", "underscore");
        seed(seller, "AXB", "other");
        seed(seller, "100%-COTTON", "percent");
        seed(seller, "100X-COTTON", "no percent");
        seed(seller, "BACK\\\\SLASH", "backslash"); // JSON-escaped: the SKU is BACK\SLASH

        assertThat(skus(page(token, "q=a_b"))).containsExactly("A_B");
        assertThat(skus(page(token, "q=100%25"))).containsExactly("100%-COTTON");
        assertThat(skus(page(token, "q=%25"))).containsExactly("100%-COTTON");
        assertThat(skus(page(token, "q=_"))).containsExactly("A_B");
        assertThat(skus(page(token, "q=k%5Cs"))).containsExactly("BACK\\SLASH");
    }

    @Test
    void ac5_skuFilterIsExactAndCaseInsensitive() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        seed(seller, "ABC-1", "One");
        seed(seller, "ABC-10", "Ten");

        assertThat(skus(page(token, "sku=abc-1"))).containsExactly("ABC-1");
        assertThat(skus(page(token, "sku=ABC"))).isEmpty();
    }

    @Test
    void filters_activeAndTrackingMode_repeatableTrackingModeIsOr() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        seed(seller, "Q-1", "q");
        UUID serialized = ProductTestSupport.createProduct(mvc, json, token,
                ProductTestSupport.body("S-1", "s").replace("QUANTITY", "SERIALIZED"));
        UUID inactive = seed(seller, "I-1", "i");
        jdbc.sql("UPDATE product SET active = false, deactivated_at = now() WHERE id = ?").param(inactive).update();

        assertThat(skus(page(token, ""))).containsExactlyInAnyOrder("Q-1", "S-1", "I-1"); // A2: inactive included
        assertThat(skus(page(token, "active=true"))).containsExactlyInAnyOrder("Q-1", "S-1");
        assertThat(skus(page(token, "active=false"))).containsExactly("I-1");
        assertThat(skus(page(token, "trackingMode=SERIALIZED"))).containsExactly("S-1");
        assertThat(skus(page(token, "trackingMode=SERIALIZED&trackingMode=QUANTITY&active=true")))
                .containsExactlyInAnyOrder("Q-1", "S-1");
        assertThat(serialized).isNotNull();
    }

    @Test
    void a3_emptyResult_returns200WithEmptyContent() throws Exception {
        mvc.perform(list(sellerToken(UUID.randomUUID()), ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.page.totalElements").value(0))
                .andExpect(jsonPath("$.page.number").value(0))
                .andExpect(jsonPath("$.page.size").value(20));
    }

    @Test
    void ac6_defaultSortIsCreatedAtDesc_allFourSortFieldsWork() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        UUID b = seed(seller, "b-sku", "Zeta");
        UUID a = seed(seller, "A-sku", "Alpha");
        UUID c = seed(seller, "C-sku", "Mu");
        times(b, 1, 30);
        times(a, 2, 10);
        times(c, 3, 20);

        assertThat(skus(page(token, ""))).containsExactly("C-sku", "A-sku", "b-sku"); // createdAt desc
        assertThat(skus(page(token, "sort=createdAt,asc"))).containsExactly("b-sku", "A-sku", "C-sku");
        assertThat(skus(page(token, "sort=sku"))).containsExactly("A-sku", "b-sku", "C-sku"); // case-insensitive
        assertThat(skus(page(token, "sort=sku,desc"))).containsExactly("C-sku", "b-sku", "A-sku");
        assertThat(skus(page(token, "sort=name,asc"))).containsExactly("A-sku", "C-sku", "b-sku");
        assertThat(skus(page(token, "sort=name,desc"))).containsExactly("b-sku", "C-sku", "A-sku");
        assertThat(skus(page(token, "sort=updatedAt,asc"))).containsExactly("A-sku", "C-sku", "b-sku");
        assertThat(skus(page(token, "sort=updatedAt,desc"))).containsExactly("b-sku", "C-sku", "A-sku");
        assertThat(skus(page(token, "sort=name,asc&sort=sku,desc"))).containsExactly("A-sku", "C-sku", "b-sku");
    }

    @Test
    void ac6_pagingIsStableWhenSortValuesAreEqual() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            UUID id = seed(seller, "P-" + i, "Same name");
            times(id, 0, 0);
            ids.add(id);
        }

        List<String> seen = new ArrayList<>();
        for (int p = 0; p < 3; p++) {
            JsonNode page = page(token, "size=2&page=" + p + "&sort=name");
            assertThat(page.path("page").path("totalElements").asInt()).isEqualTo(5);
            assertThat(page.path("page").path("totalPages").asInt()).isEqualTo(3);
            page.path("content").forEach(n -> seen.add(n.path("id").asString()));
        }
        assertThat(seen).doesNotHaveDuplicates().hasSize(5);
        assertThat(seen).containsExactlyElementsOf(ids.stream().map(UUID::toString).sorted().toList()); // id tie-breaker
    }

    @Test
    void e2_invalidQueryParameters_return400ValidationFailed() throws Exception {
        String token = sellerToken(UUID.randomUUID());
        for (String query : List.of("sort=color", "sort=sku,sideways", "sort=sku,asc,desc", "sort=id", "trackingMode=BOX",
                "active=maybe", "active=yes", "active=1", "page=2147483647", "page=107374183&size=20", "q=%00", "sku=%00", "size=101", "size=0", "page=-1", "page=abc", "size=abc")) {
            mvc.perform(list(token, query))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[0].field").exists());
        }
        mvc.perform(list(adminToken(), "sellerId=not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("sellerId"));
        mvc.perform(get("/api/v1/products/not-a-uuid").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("productId"));
        mvc.perform(list(token, "size=100")).andExpect(status().isOk());
    }

    @Test
    void e3_roleLessUserGets403_missingOrInvalidTokenGets401() throws Exception {
        String roleLess = "Bearer " + com.wfp.catalog.support.TestTokens.token(UUID.randomUUID().toString(), List.of(), null, null);
        mvc.perform(list(roleLess, "")).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        mvc.perform(get("/api/v1/products/" + UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, roleLess))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/products")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(get("/api/v1/products/" + UUID.randomUUID())).andExpect(status().isUnauthorized());
        mvc.perform(list("Bearer garbage", "")).andExpect(status().isUnauthorized());
    }

    @Test
    void ac4_ac5_nonAsciiSkusAreFoundByQAndSku_theDatabaseLowersBothSides() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        seed(seller, "\u0130ST-1", "Istanbul");
        seed(seller, "\u00c4PFEL-1", "Apple");

        assertThat(skus(page(token, "sku=%C4%B0ST-1"))).containsExactly("\u0130ST-1");
        assertThat(skus(page(token, "q=%C4%B0ST-1"))).containsExactly("\u0130ST-1");
        assertThat(skus(page(token, "sku=%C3%A4pfel-1"))).containsExactly("\u00c4PFEL-1");
        assertThat(skus(page(token, "q=%C3%A4pfel"))).containsExactly("\u00c4PFEL-1");
    }

    @Test
    void ac4_qWithBarcodeShape_matchesExactBarcodeAndTextOtherwise() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        ProductTestSupport.createProduct(mvc, json, token, ProductTestSupport.body("BC-1", "By barcode")
                .replace("}", ",\"barcode\":\"" + VALID_EAN13 + "\"}"));
        seed(seller, VALID_EAN13 + "-SKU", "Digits in the SKU");   // text match for a digit-only q
        seed(seller, "OTHER", "Other");

        assertThat(skus(page(token, "q=" + VALID_EAN13))).containsExactlyInAnyOrder("BC-1", VALID_EAN13 + "-SKU");
        assertThat(skus(page(token, "q=other"))).containsExactly("OTHER");
    }

    @Test
    void timestampsInTheListHaveMillisecondPrecision() throws Exception {
        UUID seller = UUID.randomUUID();
        UUID id = seed(seller, "T-1", "t");
        times(id, 0, 0);
        mvc.perform(list(sellerToken(seller), "")).andExpect(jsonPath("$.content[0].createdAt").value("2026-01-01T00:00:00.000Z"));
    }
}
