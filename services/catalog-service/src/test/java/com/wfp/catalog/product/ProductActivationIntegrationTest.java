package com.wfp.catalog.product;

import static com.wfp.catalog.product.ProductTestSupport.adminToken;
import static com.wfp.catalog.product.ProductTestSupport.body;
import static com.wfp.catalog.product.ProductTestSupport.sellerToken;
import static com.wfp.catalog.product.ProductTestSupport.staffToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.catalog.common.security.Roles;
import com.wfp.catalog.support.IntegrationTestBase;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** UC-CATALOG-004 (deactivate or reactivate a product). Test names cite the acceptance criterion (AC) or error flow (E). */
class ProductActivationIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    UUID seller;
    String token;
    UUID id;

    @BeforeEach
    void createProduct() throws Exception {
        seller = UUID.randomUUID();
        token = sellerToken(seller);
        id = ProductTestSupport.createProduct(mvc, json, token, body("SKU-1"));
    }

    private MockHttpServletRequestBuilder action(String callerToken, String action) {
        return post("/api/v1/products/" + id + "/" + action).header(HttpHeaders.AUTHORIZATION, callerToken);
    }

    private static MockHttpServletRequestBuilder withBody(MockHttpServletRequestBuilder request, String content) {
        return request.contentType(MediaType.APPLICATION_JSON).content(content);
    }

    private List<JsonNode> written(String eventType) {
        return jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? AND event_type = ? ORDER BY seq")
                .params(id.toString(), eventType).query(String.class).list().stream()
                .map(p -> json.readTree(p).path("data"))
                .filter(d -> !d.path("action").asString("").equals("PRODUCT_CREATED")).toList();
    }

    private long rows(String condition) {
        return jdbc.sql("SELECT count(*) FROM product WHERE id = ? AND " + condition).param(id).query(Long.class).single();
    }

    @Test
    void ac1_ac3_deactivateThenReactivate_changesState_andWritesEventAndAuditEach() throws Exception {
        mvc.perform(action(token, "deactivate")).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false)).andExpect(jsonPath("$.version").value(1));
        assertThat(rows("NOT active AND deactivated_at IS NOT NULL AND deactivated_by IS NOT NULL")).isEqualTo(1);
        JsonNode deactivated = written("catalog.ProductDeactivated.v1").getFirst();
        assertThat(deactivated.path("active").asBoolean(true)).isFalse();
        assertThat(deactivated.path("version").asInt()).isEqualTo(1);
        assertThat(deactivated.has("changedFields")).isFalse();

        mvc.perform(action(token, "reactivate")).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true)).andExpect(jsonPath("$.version").value(2));
        assertThat(rows("active AND deactivated_at IS NULL AND deactivated_by IS NULL")).isEqualTo(1);
        assertThat(written("catalog.ProductReactivated.v1").getFirst().path("active").asBoolean()).isTrue();

        List<JsonNode> audits = written("audit.AuditRecorded.v1");
        assertThat(audits).extracting(a -> a.path("action").asString())
                .containsExactly("PRODUCT_DEACTIVATED", "PRODUCT_REACTIVATED");
        assertThat(audits).allMatch(a -> a.path("sellerId").asString().equals(seller.toString()));
    }

    @Test
    void ac1_ifTheAuditEntryCannotBeWritten_theProductStaysActiveAndNoEventRemains() throws Exception {
        executeAsOwner("""
                CREATE FUNCTION fail_deactivate_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                  IF NEW.event_type = 'audit.AuditRecorded.v1' AND NEW.subject = '%s' THEN
                    RAISE EXCEPTION 'audit write failed (test)';
                  END IF;
                  RETURN NEW;
                END $$;
                CREATE TRIGGER fail_deactivate_audit BEFORE INSERT ON outbox_event
                  FOR EACH ROW EXECUTE FUNCTION fail_deactivate_audit();
                """.formatted(id));
        try {
            mvc.perform(action(token, "deactivate")).andExpect(status().isInternalServerError());
        } finally {
            executeAsOwner("DROP TRIGGER fail_deactivate_audit ON outbox_event; DROP FUNCTION fail_deactivate_audit();");
        }
        assertThat(rows("active AND version = 0")).isEqualTo(1);
        assertThat(written("catalog.ProductDeactivated.v1")).isEmpty();
    }

    @Test
    void ac2_e2_wrongState_returns409AndWritesNothing() throws Exception {
        mvc.perform(action(token, "reactivate")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        assertThat(written("catalog.ProductReactivated.v1")).isEmpty();

        mvc.perform(action(token, "deactivate")).andExpect(status().isOk());
        mvc.perform(action(token, "deactivate")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
        assertThat(written("catalog.ProductDeactivated.v1")).hasSize(1);
    }

    @Test
    void e2_parallelDeactivationsWithoutVersion_oneWins_theOthersGetInvalidStateTransition() throws Exception {
        int callers = 6;
        var start = new java.util.concurrent.CountDownLatch(1);
        var bodies = new java.util.ArrayList<String>();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(callers)) {
            var results = java.util.stream.IntStream.range(0, callers).mapToObj(i -> pool.submit(() -> {
                start.await();
                return mvc.perform(action(token, "deactivate")).andReturn().getResponse().getContentAsString();
            })).toList();
            start.countDown();
            for (var r : results) {
                bodies.add(r.get());
            }
        }
        assertThat(bodies.stream().filter(b -> b.contains("INVALID_STATE_TRANSITION"))).hasSize(callers - 1);
        assertThat(written("catalog.ProductDeactivated.v1")).hasSize(1);
    }

    @Test
    void ac4_e5_versionIsOptional_butMustMatchIfSent() throws Exception {
        mvc.perform(withBody(action(token, "deactivate"), "{\"version\":7}")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        mvc.perform(withBody(action(token, "deactivate"), "{\"version\":0}")).andExpect(status().isOk());
        // stale version and wrong state: the version mismatch is reported (TL-6)
        mvc.perform(withBody(action(token, "deactivate"), "{\"version\":0}")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        mvc.perform(withBody(action(token, "reactivate"), "{}")).andExpect(status().isOk());
        mvc.perform(withBody(action(token, "deactivate"), "{\"version\":\"2\"}")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void ac5_adminMayActOnAnySellersProduct_theAuditEntryNamesTheProductsSeller() throws Exception {
        mvc.perform(action(adminToken(), "deactivate")).andExpect(status().isOk());
        mvc.perform(action(adminToken(), "reactivate")).andExpect(status().isOk());

        JsonNode audit = written("audit.AuditRecorded.v1").getFirst();
        assertThat(audit.path("actorRoles").get(0).asString()).isEqualTo("ADMIN");
        assertThat(audit.path("sellerId").asString()).isEqualTo(seller.toString());
    }

    @Test
    void ac5_e4_workersAndManagersGet403_missingTokenGets401() throws Exception {
        for (String action : List.of("deactivate", "reactivate")) {
            for (String role : List.of(Roles.WAREHOUSE_MANAGER, Roles.WAREHOUSE_WORKER)) {
                mvc.perform(action(staffToken(role), action)).andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            }
            mvc.perform(post("/api/v1/products/" + id + "/" + action)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
        assertThat(rows("active AND version = 0")).isEqualTo(1);
    }

    @Test
    void ac6_e1_anotherSellersProduct_returns404() throws Exception {
        mvc.perform(action(sellerToken(UUID.randomUUID()), "deactivate")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(post("/api/v1/products/not-a-uuid/deactivate").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertThat(rows("active AND version = 0")).isEqualTo(1);
    }

    @Test
    void a1_e3_replayReturnsTheStoredResponse_reusedKeyReturns422() throws Exception {
        String key = UUID.randomUUID().toString();
        String first = mvc.perform(action(token, "deactivate").header("Idempotency-Key", key))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        // the key belongs to the caller (sub), so the replay uses the same token
        String replay = mvc.perform(action(token, "deactivate").header("Idempotency-Key", key))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(replay)).isEqualTo(json.readTree(first));
        assertThat(written("catalog.ProductDeactivated.v1")).hasSize(1);

        mvc.perform(action(token, "reactivate").header("Idempotency-Key", key))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }
}
