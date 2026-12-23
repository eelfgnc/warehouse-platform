package com.wfp.inbound.shipment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inbound.common.idempotency.IdempotencyService;
import com.wfp.inbound.support.IntegrationTestBase;
import com.wfp.inbound.support.TestTokens;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** UC-INBOUND-001, 002 and 006. A test name starts with the use case, then criterion (ac), flow (a, e) or rule (br). */
class InboundShipmentDraftIntegrationTest extends IntegrationTestBase {

    private static final String PATH = "/api/v1/inbound-shipments";
    /** 14 hours ahead of UTC: here it is often already tomorrow. */
    private static final ZoneId ZONE = ZoneId.of("Pacific/Kiritimati");

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    private final UUID sellerId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final String seller = token(userId, sellerId);
    private final String admin = TestTokens.bearer("ADMIN");
    private UUID warehouse;
    private UUID mug;
    private UUID phone;

    @BeforeEach
    void readModels() {
        jdbc.sql("DELETE FROM warehouse_summary").update();
        warehouse = warehouse("Street 1", true, true, "2026-01-01T00:00:00Z");
        mug = product(sellerId, "MUG", "QUANTITY", true);
        phone = product(sellerId, "PHONE", "SERIALIZED", true);
    }

    @Test
    void uc001_ac1_ac3_createsADraftWithSnapshots() throws Exception {
        String body = body(line(mug, 10) + "," + line(phone, 2000), "{\"carrier\":\" DHL \",\"trackingNumber\":\"T1\"},{}", today());
        ResultActions result = create(seller, body).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.shipTo.line1").value("Street 1"))
                .andExpect(jsonPath("$.shipTo.country").value("DE"))
                .andExpect(jsonPath("$.expectedArrivalDate").value(today().toString()))
                .andExpect(jsonPath("$.lines.length()").value(2))
                .andExpect(jsonPath("$.lines[0].lineNo").value(1))
                .andExpect(jsonPath("$.lines[0].sku").value("MUG"))
                .andExpect(jsonPath("$.lines[0].productName").value("Name of MUG"))
                .andExpect(jsonPath("$.lines[1].trackingMode").value("SERIALIZED"))
                .andExpect(jsonPath("$.lines[1].expectedQuantity").value(2000))
                .andExpect(jsonPath("$.packages[0].carrier").value("DHL"))
                .andExpect(jsonPath("$.packages[1].packageNo").value(2))
                .andExpect(jsonPath("$.packages[1].receiptFlags.length()").value(0));
        JsonNode created = read(result);
        assertThat(created.get("shipmentNumber").asString()).matches("^IN-[0-9]{8}$");
        result.andExpect(header().string(HttpHeaders.LOCATION, PATH + "/" + created.get("id").asString()));
        assertThat(jdbc.sql("SELECT warehouse_id FROM inbound_shipment WHERE id = ?").param(id(created))
                .query(UUID.class).single()).isEqualTo(warehouse);
        // the detail returns the same view
        assertThat(read(send(get(PATH + "/" + id(created)), seller, null))).isEqualTo(created);
    }

    @Test
    void uc001_a1_a2_anEmptyDraftIsAllowed() throws Exception {
        create(seller, "{}").andExpect(status().isCreated())
                .andExpect(jsonPath("$.expectedArrivalDate").doesNotExist())
                .andExpect(jsonPath("$.lines.length()").value(0));
    }

    @Test
    void uc001_ac4_e4_theDateCountsAtTheReceivingWarehouse() throws Exception {
        create(seller, body("", "", today().minusDays(1))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("expectedArrivalDate"));
        create(seller, body("", "", LocalDate.of(9_999_999, 1, 1))).andExpect(field("expectedArrivalDate"));
        create(seller, "{\"expectedArrivalDate\":\"soon\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void uc001_ac5_limits() throws Exception {
        String line = line(mug, 1);
        create(seller, body(String.join(",", Collections.nCopies(101, line)), "", null)).andExpect(field("lines"));
        create(seller, body("", String.join(",", Collections.nCopies(51, "{}")), null)).andExpect(field("packages"));
        create(seller, body(line(mug, 100_001), "", null)).andExpect(field("lines[0].expectedQuantity"));
        create(seller, body(line(mug, 0), "", null)).andExpect(field("lines[0].expectedQuantity"));
        create(seller, body("{\"expectedQuantity\":1}", "", null)).andExpect(field("lines[0].productId"));
        create(seller, body("", "{\"carrier\":\"" + "x".repeat(101) + "\"}", null)).andExpect(field("packages[0].carrier"));
        create(seller, body(line(mug, 100_000), String.join(",", Collections.nCopies(50, "{}")), null))
                .andExpect(status().isCreated());
    }

    @Test
    void uc001_ac6_ac7_idempotencyKey() throws Exception {
        send(post(PATH), seller, "{}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));

        String key = UUID.randomUUID().toString();
        String body = body(line(mug, 1), "", null);
        JsonNode first = read(create(seller, body, key).andExpect(status().isCreated()));
        assertThat(read(create(seller, body, key).andExpect(status().isCreated()))).isEqualTo(first);
        assertThat(count("inbound_shipment")).isEqualTo(1);
        create(seller, body(line(mug, 2), "", null), key).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        // E13: after an error the same key can be used again
        String retry = UUID.randomUUID().toString();
        create(seller, body(line(UUID.randomUUID(), 1), "", null), retry).andExpect(status().isUnprocessableContent());
        create(seller, body, retry).andExpect(status().isCreated());
    }

    @Test
    void uc001_ac8_ac9_ac10_productRules() throws Exception {
        UUID foreign = product(UUID.randomUUID(), "OTHER", "QUANTITY", true);
        UUID inactive = product(sellerId, "OLD", "QUANTITY", false);
        expectLineError(line(mug, 1) + "," + line(mug, 2), "DUPLICATE_PRODUCT_LINE", "lines[1].productId");
        expectLineError(line(mug, 1) + "," + line(foreign, 1), "PRODUCT_NOT_FOUND", "lines[1].productId");
        expectLineError(line(UUID.randomUUID(), 1), "PRODUCT_NOT_FOUND", "lines[0].productId");
        expectLineError(line(inactive, 1), "PRODUCT_INACTIVE", "lines[0].productId");
        expectLineError(line(phone, 2001), "TOO_MANY_UNITS", "lines[0].expectedQuantity");
        assertThat(count("inbound_shipment")).isZero();
    }

    @Test
    void uc001_ac11_withoutAReceivingWarehouseNothingIsStored() throws Exception {
        jdbc.sql("UPDATE warehouse_summary SET active = false").update();
        create(seller, body(line(mug, 1), "", null)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("NO_RECEIVING_WAREHOUSE"))
                .andExpect(jsonPath("$.detail").value("No receiving address is currently available; please try again later."));
        assertThat(count("inbound_shipment")).isZero();
    }

    @Test
    void uc001_ac12_theNewestOfTwoDefaultsIsUsed() throws Exception {
        warehouse("Older", true, true, "2025-01-01T00:00:00Z");
        warehouse("Newest", true, true, "2026-06-01T00:00:00Z");
        warehouse("Inactive", true, false, "2026-07-01T00:00:00Z");
        create(seller, "{}").andExpect(jsonPath("$.shipTo.line1").value("Newest"));
    }

    @Test
    void uc001_ac13_uc002_draftsWriteNoEvent() throws Exception {
        long before = jdbc.sql("SELECT count(*) FROM outbox_event").query(Long.class).single();
        JsonNode draft = draft();
        update(draft, line(phone, 1), "", null).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event").query(Long.class).single()).isEqualTo(before);
    }

    @Test
    void uc002_ac1_ac2_ac3_replacesTheContentAndRefreshesTheSnapshots() throws Exception {
        JsonNode draft = draft();
        jdbc.sql("UPDATE product_summary SET name = 'Renamed' WHERE product_id = ?").param(mug).update();
        // A1: the assigned warehouse stays, also when it is inactive and another one is the default
        jdbc.sql("UPDATE warehouse_summary SET address_line1 = 'Street 2', active = false").update();
        warehouse("Other", true, true, "2026-06-01T00:00:00Z");

        JsonNode saved = read(update(draft, line(phone, 1) + "," + line(mug, 10), "{},{}", today().plusDays(3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.shipTo.line1").value("Street 2"))
                .andExpect(jsonPath("$.lines[0].sku").value("PHONE"))
                .andExpect(jsonPath("$.lines[0].lineNo").value(1))
                .andExpect(jsonPath("$.lines[1].productName").value("Renamed"))
                .andExpect(jsonPath("$.packages.length()").value(2)));
        List<UUID> stored = jdbc.sql("SELECT id FROM inbound_shipment_line WHERE shipment_id = ?").param(id(draft))
                .query(UUID.class).list();
        assertThat(stored).hasSize(2).doesNotContain(UUID.fromString(draft.at("/lines/0/id").asString()));
        assertThat(read(send(get(PATH + "/" + id(draft)), seller, null))).isEqualTo(saved);
        // A2
        update(saved, "", "", null).andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.expectedArrivalDate").doesNotExist());
    }

    @Test
    void uc002_ac4_aStaleVersionChangesNothing() throws Exception {
        JsonNode draft = draft();
        update(draft, line(mug, 5), "", null).andExpect(status().isOk());
        update(draft, line(mug, 6), "", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONCURRENT_MODIFICATION"));
        send(get(PATH + "/" + id(draft)), seller, null).andExpect(jsonPath("$.lines[0].expectedQuantity").value(5));
        send(put(PATH + "/" + id(draft)), seller, "{}").andExpect(field("version"));
    }

    @Test
    void uc002_ac4_ofParallelEditsOnlyOneWins() throws Exception {
        JsonNode draft = draft();
        try (var pool = Executors.newFixedThreadPool(4)) {
            List<Callable<Integer>> edits = IntStream.range(0, 4).<Callable<Integer>>mapToObj(i -> () ->
                    update(draft, line(mug, 20 + i), "", null).andReturn().getResponse().getStatus()).toList();
            List<Integer> answers = new ArrayList<>();
            for (var answer : pool.invokeAll(edits)) {
                answers.add(answer.get());
            }
            assertThat(answers).containsExactlyInAnyOrder(200, 409, 409, 409);
        }
    }

    @Test
    void uc002_ac5_anUnchangedPutWritesNothing() throws Exception {
        JsonNode draft = draft();
        jdbc.sql("UPDATE product_summary SET name = 'Renamed' WHERE product_id = ?").param(mug).update();
        assertThat(read(update(draft, line(mug, 1), "{\"carrier\":\"DHL\"}", today()).andExpect(status().isOk())))
                .isEqualTo(draft);
    }

    @Test
    void uc002_ac6_e7_theSameRulesAsOnCreate() throws Exception {
        JsonNode draft = draft();
        update(draft, "", "", today().minusDays(1)).andExpect(field("expectedArrivalDate"));
        update(draft, line(phone, 2001), "", null).andExpect(jsonPath("$.code").value("TOO_MANY_UNITS"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUBMITTED", "RECEIVED", "CANCELLED"})
    void uc002_ac7_onlyDraftsCanBeEdited(String status) throws Exception {
        JsonNode draft = draft();
        setStatus(id(draft), status);
        update(draft, "", "", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void uc002_ac8_uc006_ac7_foreignShipmentsDoNotExist() throws Exception {
        JsonNode draft = draft();
        String other = token(UUID.randomUUID(), UUID.randomUUID());
        send(put(PATH + "/" + id(draft)), other, "{\"version\":0}").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        send(get(PATH + "/" + id(draft)), other, null).andExpect(status().isNotFound());
        send(get(PATH + "/" + UUID.randomUUID()), admin, null).andExpect(status().isNotFound());
        send(get(PATH + "/" + id(draft)), admin, null).andExpect(status().isOk());
        send(get(PATH + "/x"), seller, null).andExpect(status().isBadRequest());
    }

    @Test
    void uc006_ac1_ac2_theListIsLimitedToTheSeller() throws Exception {
        JsonNode draft = draft();
        UUID otherSeller = UUID.randomUUID();
        create(token(UUID.randomUUID(), otherSeller), "{}").andExpect(status().isCreated());

        list(seller, "sellerId=" + otherSeller).andExpect(jsonPath("$.page.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(draft.get("id").asString()))
                .andExpect(jsonPath("$.content[0].lineCount").value(1))
                .andExpect(jsonPath("$.content[0].totalExpectedQuantity").value(1))
                .andExpect(jsonPath("$.content[0].version").value(0));
        list(admin, "sellerId=" + otherSeller).andExpect(jsonPath("$.page.totalElements").value(1));
        assertThat(read(list(admin, "")).at("/page/totalElements").asInt()).isGreaterThanOrEqualTo(2);
        list(admin, "sellerId=x").andExpect(status().isBadRequest());
    }

    @Test
    void uc006_ac4_receiptDataIsShown() throws Exception {
        UUID id = id(draft());
        setStatus(id, "RECEIVED");
        jdbc.sql("UPDATE inbound_shipment_line SET received_quantity = 3, accepted_quantity = 2, rejected_quantity = 1, "
                + "put_away_quantity = 2 WHERE shipment_id = ?").param(id).update();
        jdbc.sql("UPDATE inbound_package SET receipt_flags = '{DAMAGED_PACKAGING}' WHERE shipment_id = ?").param(id).update();
        send(get(PATH + "/" + id), seller, null).andExpect(jsonPath("$.hasDiscrepancy").value(true))
                .andExpect(jsonPath("$.packagesReceivedCount").value(1))
                .andExpect(jsonPath("$.lines[0].receivedQuantity").value(3))
                .andExpect(jsonPath("$.lines[0].acceptedQuantity").value(2))
                .andExpect(jsonPath("$.lines[0].rejectedQuantity").value(1))
                .andExpect(jsonPath("$.lines[0].putAwayQuantity").value(2))
                .andExpect(jsonPath("$.packages[0].receiptFlags[0]").value("DAMAGED_PACKAGING"));
    }

    @Test
    void uc006_ac5_br4_br6_filtersAndSort() throws Exception {
        JsonNode first = read(create(seller, body("", "", today().plusDays(5))));
        JsonNode second = read(create(seller, body("", "", today().plusDays(1))));
        JsonNode third = read(create(seller, "{}"));
        setStatus(id(third), "CANCELLED");

        assertThat(numbers("")).containsExactly(number(third), number(second), number(first));
        assertThat(numbers("sort=shipmentNumber")).containsExactly(number(first), number(second), number(third));
        assertThat(numbers("sort=expectedArrivalDate,desc")).containsExactly(number(first), number(second), number(third));
        assertThat(numbers("status=CANCELLED&status=SUBMITTED")).containsExactly(number(third));
        assertThat(numbers("status=")).hasSize(3);
        assertThat(numbers("q=IN-0000")).hasSize(3);
        assertThat(numbers("q=" + number(second).toLowerCase())).containsExactly(number(second));
        assertThat(numbers("q=%25")).isEmpty();
        String created = second.get("createdAt").asString();
        assertThat(numbers("createdFrom=" + created)).contains(number(second)).doesNotContain(number(first));
        assertThat(numbers("createdTo=" + created)).containsExactly(number(first));
        assertThat(numbers("size=1&page=1")).containsExactly(number(second));
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=101", "size=0", "page=-1", "status=OPEN", "createdFrom=yesterday", "sort=sellerId",
            "sort=createdAt,up", "createdFrom=%2B300000-01-01T00:00:00Z", "createdTo=-9999-01-01T00:00:00Z"})
    void uc006_ac6_e4_invalidParameters(String query) throws Exception {
        list(seller, query).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void rolesAndCredentials() throws Exception {
        for (String role : List.of("WAREHOUSE_WORKER", "WAREHOUSE_MANAGER")) {
            create(TestTokens.bearer(role), "{}").andExpect(status().isForbidden());
            list(TestTokens.bearer(role), "").andExpect(status().isForbidden());
        }
        create(admin, "{}").andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        send(put(PATH + "/" + UUID.randomUUID()), admin, "{\"version\":0}").andExpect(status().isForbidden());
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    }

    /** UC-001 ac2, UC-006 ac3: checked on the published schema, so a new field cannot slip through. */
    @Test
    void theApiDocumentHasNoWarehouseData() throws Exception {
        JsonNode document = json.readTree(mvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString());
        List<String> fields = new ArrayList<>();
        document.at("/components/schemas").forEachEntry((schema, definition) ->
                definition.path("properties").forEachEntry((name, type) -> fields.add(name)));
        assertThat(fields).contains("shipTo", "shipmentNumber")
                .noneMatch(name -> name.toLowerCase().matches(".*(warehouse|location|userid).*"));
    }

    // ---- helpers

    private JsonNode draft() throws Exception {
        return read(create(seller, body(line(mug, 1), "{\"carrier\":\"DHL\"}", today())).andExpect(status().isCreated()));
    }

    private ResultActions create(String token, String body) throws Exception {
        return create(token, body, UUID.randomUUID().toString());
    }

    private ResultActions create(String token, String body, String key) throws Exception {
        return send(post(PATH).header(IdempotencyService.HEADER, key), token, body);
    }

    private ResultActions update(JsonNode shipment, String lines, String packages, LocalDate date) throws Exception {
        String content = body(lines, packages, date);
        return send(put(PATH + "/" + id(shipment)), seller,
                content.substring(0, content.length() - 1) + ",\"version\":" + shipment.get("version").asLong() + "}");
    }

    private ResultActions list(String token, String query) throws Exception {
        return send(get(java.net.URI.create(PATH + "?" + query)), token, null);
    }

    private List<String> numbers(String query) throws Exception {
        return read(list(seller, query).andExpect(status().isOk())).get("content").valueStream()
                .map(InboundShipmentDraftIntegrationTest::number).toList();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String token, String content) throws Exception {
        request.header(HttpHeaders.AUTHORIZATION, token);
        return mvc.perform(content == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(content));
    }

    private void expectLineError(String lines, String code, String field) throws Exception {
        create(seller, body(lines, "", null)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value(code)).andExpect(jsonPath("$.errors[0].field").value(field));
    }

    private static org.springframework.test.web.servlet.ResultMatcher field(String field) {
        return result -> {
            status().isUnprocessableContent().match(result);
            jsonPath("$.code").value("VALIDATION_FAILED").match(result);
            jsonPath("$.errors[0].field").value(field).match(result);
        };
    }

    private static String body(String lines, String packages, LocalDate date) {
        return "{\"lines\":[" + lines + "],\"packages\":[" + packages + "]"
                + (date == null ? "" : ",\"expectedArrivalDate\":\"" + date + "\"") + "}";
    }

    private static String line(UUID product, int quantity) {
        return "{\"productId\":\"" + product + "\",\"expectedQuantity\":" + quantity + "}";
    }

    private static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    private JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static UUID id(JsonNode shipment) {
        return UUID.fromString(shipment.get("id").asString());
    }

    private static String number(JsonNode shipment) {
        return shipment.get("shipmentNumber").asString();
    }

    private static String token(UUID user, UUID sellerId) {
        return "Bearer " + TestTokens.token(user.toString(), List.of("SELLER"), sellerId.toString(), null);
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE seller_id = ?").param(sellerId).query(Long.class).single();
    }

    /** The later steps have no endpoint yet, so their result is written directly. */
    private void setStatus(UUID id, String status) {
        String changes = switch (status) {
            case "CANCELLED" -> "cancelled_at = now(), cancelled_from_status = 'DRAFT'";
            case "RECEIVED" -> "submitted_at = now(), expected_arrival_date = current_date, received_at = now(), "
                    + "packages_received_count = 1, has_discrepancy = true";
            default -> "submitted_at = now(), expected_arrival_date = current_date";
        };
        jdbc.sql("UPDATE inbound_shipment SET status = ?, " + changes + " WHERE id = ?").params(status, id).update();
    }

    private UUID product(UUID owner, String sku, String mode, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO product_summary (product_id, seller_id, sku, name, tracking_mode, active, source_version)
                VALUES (?, ?, ?, ?, ?, ?, 1)
                """).params(id, owner, sku, "Name of " + sku, mode, active).update();
        return id;
    }

    private UUID warehouse(String street, boolean isDefault, boolean active, String occurredAt) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO warehouse_summary (warehouse_id, code, name, address_line1, address_city, address_country,
                    time_zone, default_for_inbound, active, source_version, source_occurred_at)
                VALUES (?, 'WH1', 'Main', ?, 'Berlin', 'DE', ?, ?, ?, 1, ?::timestamptz)
                """).params(id, street, ZONE.getId(), isDefault, active, occurredAt).update();
        return id;
    }
}
