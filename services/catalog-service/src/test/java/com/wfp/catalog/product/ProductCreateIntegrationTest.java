package com.wfp.catalog.product;

import static com.wfp.catalog.product.ProductTestSupport.VALID_EAN13;
import static com.wfp.catalog.product.ProductTestSupport.adminToken;
import static com.wfp.catalog.product.ProductTestSupport.body;
import static com.wfp.catalog.product.ProductTestSupport.create;
import static com.wfp.catalog.product.ProductTestSupport.sellerToken;
import static com.wfp.catalog.product.ProductTestSupport.staffToken;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.catalog.common.security.Roles;
import com.wfp.catalog.support.IntegrationTestBase;
import com.wfp.catalog.support.KafkaTestSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** UC-CATALOG-001 (create a product). Test names cite the acceptance criterion (AC) or error flow (E). */
class ProductCreateIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    private long count(String sql, Object... params) {
        return jdbc.sql(sql).params(params).query(Long.class).single();
    }

    private String uniqueSku() {
        return "SKU-" + UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void ac1_validRequest_returns201WithLocationAndDefaults() throws Exception {
        UUID sellerId = UUID.randomUUID();
        String sku = uniqueSku();

        String response = mvc.perform(create(sellerToken(sellerId), """
                        {"sku":"%s","name":"Coffee Mug","description":"Ceramic","weightGrams":350,"lengthMm":120,
                         "widthMm":90,"heightMm":100,"trackingMode":"SERIALIZED","barcode":"%s"}
                        """.formatted(sku, VALID_EAN13)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/api/v1/products/")))
                .andExpect(jsonPath("$.sellerId").value(sellerId.toString()))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.trackingModeLocked").value(false))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.sku").value(sku))
                .andExpect(jsonPath("$.trackingMode").value("SERIALIZED"))
                .andExpect(jsonPath("$.barcode").value(VALID_EAN13))
                .andExpect(jsonPath("$.createdAt").exists())
                .andReturn().getResponse().getContentAsString();

        String id = json.readTree(response).path("id").asString();
        assertThat(count("SELECT count(*) FROM product WHERE id = ?::uuid AND seller_id = ? AND created_by IS NOT NULL",
                id, sellerId)).isEqualTo(1);
    }

    @Test
    void ac2_productCreatedEventAndAuditEntryAreWrittenInTheSameTransaction() throws Exception {
        UUID sellerId = UUID.randomUUID();
        String sku = uniqueSku();
        UUID id = ProductTestSupport.createProduct(mvc, json, sellerToken(sellerId), """
                {"sku":"%s","name":"Mug","description":"not in the event","weightGrams":350,"lengthMm":120,
                 "widthMm":90,"heightMm":100,"trackingMode":"QUANTITY","barcode":"%s"}
                """.formatted(sku, VALID_EAN13));

        List<String> payloads = jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ? ORDER BY seq")
                .param(id.toString()).query(String.class).list();
        assertThat(payloads).hasSize(2);

        JsonNode created = json.readTree(payloads.get(0));
        assertThat(created.path("type").asString()).isEqualTo("catalog.ProductCreated.v1");
        assertThat(created.path("sellerid").asString()).isEqualTo(sellerId.toString());
        JsonNode data = created.path("data");
        assertThat(data.path("productId").asString()).isEqualTo(id.toString());
        assertThat(data.path("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(data.path("sku").asString()).isEqualTo(sku);
        assertThat(data.path("name").asString()).isEqualTo("Mug");
        assertThat(data.path("barcode").asString()).isEqualTo(VALID_EAN13);
        assertThat(data.path("trackingMode").asString()).isEqualTo("QUANTITY");
        assertThat(data.path("active").asBoolean()).isTrue();
        assertThat(data.path("trackingModeLocked").asBoolean()).isFalse();
        assertThat(data.path("weightGrams").asInt()).isEqualTo(350);
        assertThat(data.path("lengthMm").asInt()).isEqualTo(120);
        assertThat(data.path("widthMm").asInt()).isEqualTo(90);
        assertThat(data.path("heightMm").asInt()).isEqualTo(100);
        assertThat(data.path("version").asInt()).isZero();
        assertThat(data.path("occurredAt").asString()).endsWith("Z");
        assertThat(data.has("description")).as("TL-8: no description in the snapshot").isFalse();

        JsonNode audit = json.readTree(payloads.get(1));
        assertThat(audit.path("type").asString()).isEqualTo("audit.AuditRecorded.v1");
        JsonNode auditData = audit.path("data");
        assertThat(auditData.path("action").asString()).isEqualTo("PRODUCT_CREATED");
        assertThat(auditData.path("resourceType").asString()).isEqualTo("PRODUCT");
        assertThat(auditData.path("resourceId").asString()).isEqualTo(id.toString());
        assertThat(auditData.path("sellerId").asString()).isEqualTo(sellerId.toString());
        assertThat(auditData.path("actorRoles").get(0).asString()).isEqualTo("SELLER");
        assertThat(auditData.path("details").path("sku").asString()).isEqualTo(sku);
        assertThat(auditData.path("details").path("name").asString()).isEqualTo("Mug");
        assertThat(auditData.path("details").path("trackingMode").asString()).isEqualTo("QUANTITY");
        assertThat(auditData.has("warehouseId")).isFalse();
    }

    @Test
    void ac2_productCreatedIsPublishedToKafkaExactlyOnce() throws Exception {
        UUID sellerId = UUID.randomUUID();
        UUID id = ProductTestSupport.createProduct(mvc, json, sellerToken(sellerId), body(uniqueSku()));

        try (var consumer = KafkaTestSupport.consumer(kafkaBootstrapServers(), "catalog.product.events")) {
            var records = new ArrayList<>(KafkaTestSupport.poll(consumer, 1, Duration.ofSeconds(20)));
            records.addAll(KafkaTestSupport.poll(consumer, Integer.MAX_VALUE, Duration.ofSeconds(2)));
            var mine = records.stream().filter(r -> id.toString().equals(r.key())).toList();
            assertThat(mine).hasSize(1);
            assertThat(json.readTree(mine.getFirst().value()).path("type").asString())
                    .isEqualTo("catalog.ProductCreated.v1");
        }
    }

    @Test
    void ac3_duplicateSkuIgnoringCase_returns409_otherSellerMayUseTheSameSku() throws Exception {
        UUID seller = UUID.randomUUID();
        String sku = uniqueSku();
        mvc.perform(create(sellerToken(seller), body(sku.toUpperCase()))).andExpect(status().isCreated());

        mvc.perform(create(sellerToken(seller), body(sku.toLowerCase())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_SKU"))
                .andExpect(header().string("Content-Type", MediaType.APPLICATION_PROBLEM_JSON_VALUE));

        mvc.perform(create(sellerToken(UUID.randomUUID()), body(sku.toUpperCase()))).andExpect(status().isCreated());
    }

    @Test
    void ac3_concurrentRequestsWithTheSameSku_exactlyOneWins_theDatabaseIndexDecides() throws Exception {
        UUID seller = UUID.randomUUID();
        String sku = uniqueSku();
        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String variant = i % 2 == 0 ? sku.toUpperCase() : sku.toLowerCase();
                results.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return mvc.perform(create(sellerToken(seller), body(variant))).andReturn().getResponse().getStatus();
                }));
            }
            ready.await();
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : results) {
                statuses.add(f.get());
            }
            assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
            assertThat(statuses).filteredOn(s -> s == 409).hasSize(threads - 1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("SELECT count(*) FROM product WHERE seller_id = ?", seller)).isEqualTo(1);
        // the losers wrote neither an event nor an audit entry: count by seller, so orphans of failed requests show up
        assertThat(count("SELECT count(*) FROM outbox_event WHERE payload->>'sellerid' = ?", seller.toString())).isEqualTo(2);
    }

    @Test
    void ac4_skuAndNameAreTrimmedBeforeUniquenessCheckAndStorage() throws Exception {
        UUID seller = UUID.randomUUID();
        String sku = uniqueSku();
        mvc.perform(create(sellerToken(seller), body("  " + sku + "  ", "  Mug  ")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sku").value(sku))
                .andExpect(jsonPath("$.name").value("Mug"));

        mvc.perform(create(sellerToken(seller), body(" " + sku.toLowerCase())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_SKU"));
        assertThat(count("SELECT count(*) FROM product WHERE seller_id = ? AND sku = ?", seller, sku)).isEqualTo(1);
    }

    @Test
    void ac5_missingWeightOrDimension_returns422WithErrors() throws Exception {
        String token = sellerToken(UUID.randomUUID());
        for (String field : List.of("weightGrams", "lengthMm", "widthMm", "heightMm")) {
            String missing = body(uniqueSku()).replaceAll("\"" + field + "\":\\d+,?", "");
            mvc.perform(create(token, missing))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[0].field").value(field));
        }
    }

    @Test
    void ac5_zeroOrNegativeValues_return422() throws Exception {
        String token = sellerToken(UUID.randomUUID());
        for (String field : List.of("weightGrams", "lengthMm", "widthMm", "heightMm")) {
            for (String bad : List.of("0", "-5")) {
                String invalid = body(uniqueSku()).replaceAll("\"" + field + "\":\\d+", "\"" + field + "\":" + bad);
                mvc.perform(create(token, invalid))
                        .andExpect(status().isUnprocessableContent())
                        .andExpect(jsonPath("$.errors[0].field").value(field));
            }
        }
    }

    @Test
    void e1_otherFieldRuleViolations_return422_malformedJsonAndWrongTypesReturn400() throws Exception {
        String token = sellerToken(UUID.randomUUID());
        mvc.perform(create(token, "{}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.type").value("urn:wfp:problem:validation-failed"))
                .andExpect(jsonPath("$.correlationId").exists());
        mvc.perform(create(token, body("   ")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("sku"));
        mvc.perform(create(token, body("X".repeat(65))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("sku"));
        mvc.perform(create(token, body(uniqueSku(), "N".repeat(201))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("name"));
        mvc.perform(create(token, body(uniqueSku()).replace("}", ",\"description\":\"" + "d".repeat(4001) + "\"}")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("description"));

        mvc.perform(create(token, "{not json")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        mvc.perform(create(token, body(uniqueSku()).replace("350", "\"heavy\"")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void e1_trackingModeIsRequired() throws Exception {
        mvc.perform(create(sellerToken(UUID.randomUUID()),
                        body(uniqueSku()).replaceAll(",\\s*\"trackingMode\":\"QUANTITY\"", "")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("trackingMode"));
    }

    @Test
    void ac6_barcodeWithWrongCheckDigitOrLength_returns422_twoProductsMayShareAValidBarcode() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        for (String bad : List.of("4006381333932", "400638133393", "4006381333A31", "123456789", "")) {
            mvc.perform(create(token, body(uniqueSku()).replace("}", ",\"barcode\":\"" + bad + "\"}")))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.errors[0].field").value("barcode"));
        }
        String withBarcode = body(uniqueSku()).replace("}", ",\"barcode\":\"" + VALID_EAN13 + "\"}");
        mvc.perform(create(token, withBarcode)).andExpect(status().isCreated());
        mvc.perform(create(token, body(uniqueSku()).replace("}", ",\"barcode\":\"" + VALID_EAN13 + "\"}")))
                .andExpect(status().isCreated());
    }

    @Test
    void ac7_idempotentReplay_returnsSameProduct_noSecondProductEventOrAuditEntry() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        String key = UUID.randomUUID().toString();
        String requestBody = body(uniqueSku());

        String first = mvc.perform(create(token, requestBody).header("Idempotency-Key", key))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        var replay = mvc.perform(create(token, requestBody).header("Idempotency-Key", key))
                .andExpect(status().isCreated()).andReturn().getResponse();

        assertThat(json.readTree(replay.getContentAsString())).isEqualTo(json.readTree(first));
        assertThat(replay.getHeader("Location")).endsWith(json.readTree(first).path("id").asString());
        assertThat(count("SELECT count(*) FROM product WHERE seller_id = ?", seller)).isEqualTo(1);
        assertThat(count("""
                SELECT count(*) FROM outbox_event WHERE event_type = 'catalog.ProductCreated.v1'
                AND subject IN (SELECT id::text FROM product WHERE seller_id = ?)
                """, seller)).isEqualTo(1);
        assertThat(count("""
                SELECT count(*) FROM outbox_event WHERE event_type = 'audit.AuditRecorded.v1'
                AND subject IN (SELECT id::text FROM product WHERE seller_id = ?)
                """, seller)).isEqualTo(1);
    }

    @Test
    void e4_sameKeyDifferentBody_returns422_invalidKeyReturns400() throws Exception {
        String token = sellerToken(UUID.randomUUID());
        String key = UUID.randomUUID().toString();
        mvc.perform(create(token, body(uniqueSku())).header("Idempotency-Key", key)).andExpect(status().isCreated());

        mvc.perform(create(token, body(uniqueSku())).header("Idempotency-Key", key))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        mvc.perform(create(token, body(uniqueSku())).header("Idempotency-Key", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
    }

    @Test
    void e2_duplicateSkuWithKey_releasesTheKey_andWritesNothing() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        String sku = uniqueSku();
        mvc.perform(create(token, body(sku))).andExpect(status().isCreated());
        String key = UUID.randomUUID().toString();

        mvc.perform(create(token, body(sku)).header("Idempotency-Key", key))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DUPLICATE_SKU"));

        assertThat(count("SELECT count(*) FROM idempotency_record WHERE idempotency_key = ?", key)).isZero();
        assertThat(count("SELECT count(*) FROM product WHERE seller_id = ?", seller)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM outbox_event WHERE payload->>'sellerid' = ?", seller.toString()))
                .as("only the first product's event and audit entry").isEqualTo(2);
    }

    @Test
    void e3_sellerIdInBodyDifferingFromToken_returns422_equalSellerIdIsAccepted() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        mvc.perform(create(token, body(uniqueSku()).replace("}", ",\"sellerId\":\"" + UUID.randomUUID() + "\"}")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("sellerId"));
        mvc.perform(create(token, body(uniqueSku()).replace("}", ",\"sellerId\":\"" + seller + "\"}")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sellerId").value(seller.toString()));
    }

    @Test
    void e5_nonSellerRolesGet403_missingOrInvalidCredentialsGet401() throws Exception {
        for (String token : List.of(adminToken(), staffToken(Roles.WAREHOUSE_MANAGER), staffToken(Roles.WAREHOUSE_WORKER))) {
            mvc.perform(create(token, body(uniqueSku())))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
        mvc.perform(post("/api/v1/products").contentType(MediaType.APPLICATION_JSON).content(body(uniqueSku())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(post("/api/v1/products").header(HttpHeaders.AUTHORIZATION, "Bearer garbage")
                        .contentType(MediaType.APPLICATION_JSON).content(body(uniqueSku())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ac2_ifTheAuditEntryCannotBeWritten_neitherProductNorEventRemain() throws Exception {
        UUID seller = UUID.randomUUID();
        executeAsOwner("""
                CREATE FUNCTION fail_audit_for_test() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                  IF NEW.event_type = 'audit.AuditRecorded.v1' AND NEW.payload->>'sellerid' = '%s' THEN
                    RAISE EXCEPTION 'audit write failed (test)';
                  END IF;
                  RETURN NEW;
                END $$;
                CREATE TRIGGER fail_audit_for_test BEFORE INSERT ON outbox_event
                  FOR EACH ROW EXECUTE FUNCTION fail_audit_for_test();
                """.formatted(seller));
        try {
            mvc.perform(create(sellerToken(seller), body(uniqueSku())))
                    .andExpect(status().isInternalServerError());
        } finally {
            executeAsOwner("DROP TRIGGER fail_audit_for_test ON outbox_event; DROP FUNCTION fail_audit_for_test();");
        }
        assertThat(count("SELECT count(*) FROM product WHERE seller_id = ?", seller)).isZero();
        assertThat(count("SELECT count(*) FROM outbox_event WHERE payload->>'sellerid' = ?", seller.toString())).isZero();
    }

    @Test
    void e1_unknownTrackingModeStringIs422_numbersBooleansAndOrdinalsAre400() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        for (String value : List.of("\"BOX\"", "\"quantity\"", "\"\"", "\"0\"", "\"1\"")) {
            mvc.perform(create(token, body(uniqueSku()).replace("\"QUANTITY\"", value)))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[0].field").value("trackingMode"))
                    .andExpect(jsonPath("$.errors[0].message").value("must be one of QUANTITY, SERIALIZED"));
        }
        for (String value : List.of("0", "1", "true", "{}", "[]")) {
            mvc.perform(create(token, body(uniqueSku()).replace("\"QUANTITY\"", value)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        }
        assertThat(count("SELECT count(*) FROM product WHERE seller_id = ?", seller)).isZero();
    }

    @Test
    void e1_numbersAreNotCoercedAndTextFieldsRejectNonText() throws Exception {
        UUID seller = UUID.randomUUID();
        String token = sellerToken(seller);
        for (String bad : List.of(
                body(uniqueSku()).replace("350", "1.9"), body(uniqueSku()).replace("350", "\"350\""),
                body(uniqueSku()).replace("350", "350.0"),
                "{\"sku\":12345,\"name\":\"n\",\"weightGrams\":1,\"lengthMm\":1,\"widthMm\":1,\"heightMm\":1,\"trackingMode\":\"QUANTITY\"}",
                body(uniqueSku(), "n").replace("\"n\"", "true"))) {
            mvc.perform(create(token, bad)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        }
        assertThat(count("SELECT count(*) FROM product WHERE seller_id = ?", seller)).isZero();
    }

    @Test
    void e1_nulCharacterInFreeText_returns422NotA500() throws Exception {
        String token = sellerToken(UUID.randomUUID());
        mvc.perform(create(token, body("A\\u0000B"))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("sku"));
        mvc.perform(create(token, body(uniqueSku(), "N\\u0000")))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.errors[0].field").value("name"));
        mvc.perform(create(token, body(uniqueSku()).replace("}", ",\"description\":\"d\\u0000\"}")))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.errors[0].field").value("description"));
    }

    @Test
    void timestampsAlwaysHaveMillisecondPrecision_inResponseAndEvents() throws Exception {
        UUID id = ProductTestSupport.createProduct(mvc, json, sellerToken(UUID.randomUUID()), body(uniqueSku()));
        jdbc.sql("UPDATE product SET created_at = '2026-01-01T00:00:00Z', updated_at = '2026-01-01T00:00:00Z' WHERE id = ?")
                .param(id).update();
        var pattern = "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/products/" + id)
                        .header(HttpHeaders.AUTHORIZATION, adminToken()))
                .andExpect(jsonPath("$.createdAt").value("2026-01-01T00:00:00.000Z"))
                .andExpect(jsonPath("$.updatedAt").value("2026-01-01T00:00:00.000Z"));
        for (String payload : jdbc.sql("SELECT payload::text FROM outbox_event WHERE subject = ?").param(id.toString())
                .query(String.class).list()) {
            JsonNode envelope = json.readTree(payload);
            assertThat(envelope.path("time").asString()).matches(pattern);
            assertThat(envelope.path("data").path("occurredAt").asString()).matches(pattern);
        }
    }
}
