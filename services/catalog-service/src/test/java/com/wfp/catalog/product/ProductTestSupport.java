package com.wfp.catalog.product;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wfp.catalog.common.security.Roles;
import com.wfp.catalog.support.TestTokens;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Shared helpers of the product integration tests: tokens of one seller / staff users and a valid request body. */
final class ProductTestSupport {

    static final String VALID_EAN13 = "4006381333931";

    private ProductTestSupport() {
    }

    static String sellerToken(UUID sellerId) {
        return "Bearer " + TestTokens.token(UUID.randomUUID().toString(), List.of(Roles.SELLER), sellerId.toString(), null);
    }

    static String staffToken(String role) {
        return "Bearer " + TestTokens.token(UUID.randomUUID().toString(), List.of(role), null,
                List.of(UUID.randomUUID().toString()));
    }

    static String adminToken() {
        return "Bearer " + TestTokens.token(UUID.randomUUID().toString(), List.of(Roles.ADMIN), null, null);
    }

    static String body(String sku) {
        return body(sku, "Coffee Mug");
    }

    static String body(String sku, String name) {
        return """
                {"sku":"%s","name":"%s","weightGrams":350,"lengthMm":120,"widthMm":90,"heightMm":100,
                 "trackingMode":"QUANTITY"}
                """.formatted(sku, name);
    }

    static MockHttpServletRequestBuilder create(String token, String json) {
        return post("/api/v1/products").header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON).content(json);
    }

    /** Creates a product through the API and returns its ID. */
    static UUID createProduct(MockMvc mvc, JsonMapper mapper, String token, String json) throws Exception {
        String response = mvc.perform(create(token, json)).andReturn().getResponse().getContentAsString();
        JsonNode node = mapper.readTree(response);
        return UUID.fromString(node.path("id").asString());
    }
}
