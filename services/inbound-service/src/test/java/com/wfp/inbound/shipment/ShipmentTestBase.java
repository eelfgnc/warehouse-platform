package com.wfp.inbound.shipment;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inbound.common.idempotency.IdempotencyService;
import com.wfp.inbound.support.IntegrationTestBase;
import com.wfp.inbound.support.TestTokens;
import java.net.URI;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A seller with two products, a receiving warehouse, and short forms of the requests. */
abstract class ShipmentTestBase extends IntegrationTestBase {

    protected static final String PATH = "/api/v1/inbound-shipments";
    /** 14 hours ahead of UTC: here it is often already tomorrow. */
    protected static final ZoneId ZONE = ZoneId.of("Pacific/Kiritimati");

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;

    protected final UUID sellerId = UUID.randomUUID();
    protected final UUID userId = UUID.randomUUID();
    protected final String seller = token(userId, sellerId);
    protected final String admin = TestTokens.bearer("ADMIN");
    protected UUID warehouse;
    protected UUID mug;
    protected UUID phone;

    @BeforeEach
    void readModels() {
        jdbc.sql("DELETE FROM warehouse_summary").update();
        warehouse = warehouse("Street 1", true, true, "2026-01-01T00:00:00Z");
        mug = product(sellerId, "MUG", "QUANTITY", true);
        phone = product(sellerId, "PHONE", "SERIALIZED", true);
    }

    protected JsonNode draft() throws Exception {
        return read(create(seller, body(line(mug, 1), "{\"carrier\":\"DHL\"}", today())).andExpect(status().isCreated()));
    }

    protected ResultActions create(String token, String body) throws Exception {
        return create(token, body, UUID.randomUUID().toString());
    }

    protected ResultActions create(String token, String body, String key) throws Exception {
        return send(post(PATH).header(IdempotencyService.HEADER, key), token, body);
    }

    protected ResultActions update(JsonNode shipment, String lines, String packages, LocalDate date) throws Exception {
        String content = body(lines, packages, date);
        return send(put(PATH + "/" + id(shipment)), seller,
                content.substring(0, content.length() - 1) + ",\"version\":" + shipment.get("version").asLong() + "}");
    }

    protected ResultActions list(String token, String query) throws Exception {
        return send(get(URI.create(PATH + "?" + query)), token, null);
    }

    protected List<String> numbers(String query) throws Exception {
        return read(list(seller, query).andExpect(status().isOk())).get("content").valueStream()
                .map(ShipmentTestBase::number).toList();
    }

    protected ResultActions send(MockHttpServletRequestBuilder request, String token, String content) throws Exception {
        request.header(HttpHeaders.AUTHORIZATION, token);
        return mvc.perform(content == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(content));
    }

    protected void expectLineError(String lines, String code, String field) throws Exception {
        create(seller, body(lines, "", null)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value(code)).andExpect(jsonPath("$.errors[0].field").value(field));
    }

    protected static ResultMatcher field(String field) {
        return result -> {
            status().isUnprocessableContent().match(result);
            jsonPath("$.code").value("VALIDATION_FAILED").match(result);
            jsonPath("$.errors[0].field").value(field).match(result);
        };
    }

    protected static String body(String lines, String packages, LocalDate date) {
        return "{\"lines\":[" + lines + "],\"packages\":[" + packages + "]"
                + (date == null ? "" : ",\"expectedArrivalDate\":\"" + date + "\"") + "}";
    }

    protected static String line(UUID product, int quantity) {
        return "{\"productId\":\"" + product + "\",\"expectedQuantity\":" + quantity + "}";
    }

    protected static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    protected JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    protected static UUID id(JsonNode shipment) {
        return UUID.fromString(shipment.get("id").asString());
    }

    protected static String number(JsonNode shipment) {
        return shipment.get("shipmentNumber").asString();
    }

    protected static String token(UUID user, UUID sellerId) {
        return "Bearer " + TestTokens.token(user.toString(), List.of("SELLER"), sellerId.toString(), null);
    }

    protected long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE seller_id = ?").param(sellerId).query(Long.class).single();
    }

    /** The later steps have no endpoint yet, so their result is written directly. */
    protected void setStatus(UUID id, String status) {
        String changes = switch (status) {
            case "CANCELLED" -> "cancelled_at = now(), cancelled_from_status = 'DRAFT'";
            case "RECEIVED" -> "submitted_at = now(), expected_arrival_date = current_date, received_at = now(), "
                    + "packages_received_count = 1, has_discrepancy = true";
            default -> "submitted_at = now(), expected_arrival_date = current_date";
        };
        jdbc.sql("UPDATE inbound_shipment SET status = ?, " + changes + " WHERE id = ?").params(status, id).update();
    }

    protected UUID product(UUID owner, String sku, String mode, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO product_summary (product_id, seller_id, sku, name, tracking_mode, active, source_version)
                VALUES (?, ?, ?, ?, ?, ?, 1)
                """).params(id, owner, sku, "Name of " + sku, mode, active).update();
        return id;
    }

    protected UUID warehouse(String street, boolean isDefault, boolean active, String occurredAt) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO warehouse_summary (warehouse_id, code, name, address_line1, address_city, address_country,
                    time_zone, default_for_inbound, active, source_version, source_occurred_at)
                VALUES (?, 'WH1', 'Main', ?, 'Berlin', 'DE', ?, ?, ?, 1, ?::timestamptz)
                """).params(id, street, ZONE.getId(), isDefault, active, occurredAt).update();
        return id;
    }
}
