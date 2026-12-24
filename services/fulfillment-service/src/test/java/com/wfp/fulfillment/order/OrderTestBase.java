package com.wfp.fulfillment.order;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wfp.fulfillment.support.IntegrationTestBase;
import com.wfp.fulfillment.support.InventoryStub;
import com.wfp.fulfillment.support.TestTokens;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A seller of its own for every test, with fictional buyer data. */
abstract class OrderTestBase extends IntegrationTestBase {

    static final String ORDERS = "/api/v1/fulfillment-orders";
    static final String NAME = "Testy Exampleton";
    static final String PHONE = "+15550100199";
    static final String EMAIL = "testy.exampleton@example.test";
    static final String LINE1 = "1 Imaginary Lane";
    static final String LINE2 = "Flat Zz-9";
    static final String CITY = "Nowhereville";
    static final String POSTAL_CODE = "ZZ-00001";
    static final String REGION = "Fictiland";
    static final List<String> PERSONAL = List.of(NAME, PHONE, EMAIL, LINE1, LINE2, CITY, POSTAL_CODE, REGION);

    record Result(int status, JsonNode body, String location) {
    }

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired JdbcClient jdbc;

    final UUID sellerId = UUID.randomUUID();
    final UUID userId = UUID.randomUUID();
    final String seller = token(userId, sellerId, "SELLER");

    @BeforeEach
    void resetInventory() {
        InventoryStub.reset();
    }

    static String token(UUID user, UUID sellerId, String... roles) {
        return "Bearer " + TestTokens.token(user.toString(), List.of(roles),
                sellerId == null ? null : sellerId.toString(), null);
    }

    UUID product(UUID owner, String sku, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO product_summary (product_id, seller_id, sku, name, tracking_mode, active,
                                             tracking_mode_locked, source_version, source_occurred_at)
                VALUES (?, ?, ?, 'Mug', 'QUANTITY', ?, false, 1, now())
                """).params(id, owner, sku, active).update();
        return id;
    }

    UUID product() {
        return product(sellerId, "SKU-" + UUID.randomUUID(), true);
    }

    static Map<String, Object> line(UUID productId, Object quantity) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("productId", productId);
        line.put("quantity", quantity);
        return line;
    }

    /** A valid request body; tests change the maps. */
    static Map<String, Object> order(List<Map<String, Object>> lines) {
        Map<String, Object> address = new LinkedHashMap<>(Map.of("line1", LINE1, "line2", LINE2, "city", CITY,
                "postalCode", POSTAL_CODE, "region", REGION, "country", "US"));
        Map<String, Object> recipient = new LinkedHashMap<>(Map.of("name", NAME, "phone", PHONE, "email", EMAIL,
                "address", address));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("externalOrderReference", "EXT-1");
        body.put("salesChannel", "Etsy");
        body.put("recipient", recipient);
        body.put("lines", new ArrayList<>(lines));
        return body;
    }

    Result create(String authorization, String key, Object body) throws Exception {
        var request = post(ORDERS).contentType("application/json")
                .content(body instanceof String raw ? raw : json.writeValueAsString(body));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return result(mvc.perform(request).andReturn().getResponse());
    }

    Result create(Object body) throws Exception {
        return create(seller, UUID.randomUUID().toString(), body);
    }

    /** @param path what follows the collection URL: empty, {@code ?query} or {@code /id} */
    Result read(String authorization, String path) throws Exception {
        var request = get(java.net.URI.create(ORDERS + path));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return result(mvc.perform(request).andReturn().getResponse());
    }

    private Result result(org.springframework.mock.web.MockHttpServletResponse response) throws Exception {
        String content = response.getContentAsString();
        return new Result(response.getStatus(), content.isEmpty() ? null : json.readTree(content),
                response.getHeader("Location"));
    }

    long ordersOf(UUID owner) {
        return jdbc.sql("SELECT count(*) FROM fulfillment_order WHERE seller_id = ?").param(owner)
                .query(Long.class).single();
    }

    long eventsOf(UUID owner) {
        return jdbc.sql("SELECT count(*) FROM outbox_event WHERE payload->>'sellerid' = ?").param(owner.toString())
                .query(Long.class).single();
    }

    long keysOf(UUID user) {
        return jdbc.sql("SELECT count(*) FROM idempotency_record WHERE caller_id = ?").param(user)
                .query(Long.class).single();
    }
}
