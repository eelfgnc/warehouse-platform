package com.wfp.activity.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wfp.activity.common.security.Roles;
import com.wfp.activity.support.IntegrationTestBase;
import com.wfp.activity.support.TestTokens;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * UC-ACTIVITY-002, the seller view of the audit log. The table is append-only and shared with the other tests, so
 * every test uses a seller of its own.
 */
class SellerAuditEntryIntegrationTest extends IntegrationTestBase {

    private static final String PATH = "/api/v1/audit-entries";
    private static final Instant T0 = Instant.parse("2026-04-01T10:00:00Z");

    private final UUID seller = UUID.randomUUID();
    private final String orderId = UUID.randomUUID().toString();

    @Autowired MockMvc mvc;
    @Autowired AuditEntryRepository entries;
    @Autowired AuditProperties properties;

    /** UC-ACTIVITY-002 BR-2: the configured list is exactly the documented one; a new entry needs a decision. */
    @Test
    void configuredAllowlistIsTheDocumentedList() {
        assertThat(properties.sellerVisibleActions()).containsExactlyInAnyOrder(
                "SELLER_PROFILE_UPDATED",
                "PRODUCT_CREATED", "PRODUCT_UPDATED", "PRODUCT_DEACTIVATED", "PRODUCT_REACTIVATED",
                "TRACKING_MODE_RESTORED",
                "INBOUND_SHIPMENT_SUBMITTED", "INBOUND_SHIPMENT_CANCELLED", "INBOUND_RECEIPT_RECORDED",
                "INSPECTION_COMPLETED", "PUT_AWAY_RECORDED",
                "STOCK_ADJUSTED", "QUARANTINE_LOT_CREATED", "QUARANTINE_DECISION_MADE", "QUARANTINE_DISPOSED",
                "QUARANTINE_RETURNED", "LOW_STOCK_THRESHOLD_CHANGED",
                "FULFILLMENT_ORDER_CREATED", "FULFILLMENT_ORDER_CANCELLED", "FULFILLMENT_ORDER_PUT_ON_HOLD",
                "RESERVATION_RETRIED", "ORDER_PICKED", "ORDER_PACKED", "ORDER_SHIPPED", "ORDER_TRACKING_CORRECTED",
                "RETURN_TO_SELLER_ORDER_CREATED",
                "ATTACHMENT_UPLOADED", "ATTACHMENT_DELETED");
    }

    /**
     * UC-ACTIVITY-002 AC, main flow 3 and BR-3: an entry has six fields and nothing else, so no details, actor ID,
     * warehouse, trace ID or event data can be in the response.
     */
    @Test
    void returnsOnlyTheSellerSafeFields() throws Exception {
        String actor = UUID.randomUUID().toString();
        UUID warehouse = UUID.randomUUID();
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        UUID id = entry().action("ORDER_PACKED").actor(actor).warehouse(warehouse).traceId(traceId)
                .details("{\"note\": \"staff-only secret\", \"warehouseId\": \"" + warehouse + "\"}").save();

        String body = list(token(), "resourceType", "FULFILLMENT_ORDER", "resourceId", orderId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(id.toString()))
                .andExpect(jsonPath("$.content[0].action").value("ORDER_PACKED"))
                .andExpect(jsonPath("$.content[0].resourceType").value("FULFILLMENT_ORDER"))
                .andExpect(jsonPath("$.content[0].resourceId").value(orderId))
                .andExpect(jsonPath("$.content[0].occurredAt").value("2026-04-01T10:00:00.000Z"))
                .andExpect(jsonPath("$.content[0].actorRoles", contains("WAREHOUSE_WORKER")))
                .andReturn().getResponse().getContentAsString();

        assertThat(JsonPath.<Map<String, Object>>read(body, "$.content[0]")).containsOnlyKeys(
                "id", "action", "resourceType", "resourceId", "occurredAt", "actorRoles");
        assertThat(body).doesNotContain(actor, warehouse.toString(), traceId, "staff-only", "inventory-service",
                seller.toString());
    }

    /**
     * UC-ACTIVITY-002 AC, BR-1 and BR-4: internal and staff actions never appear, neither in the list nor in the
     * total, and neither does an action that nobody has allowed yet.
     */
    @Test
    void actionsOutsideTheAllowlistNeverAppear() throws Exception {
        List<String> hidden = List.of("INVENTORY_RESERVED", "RESERVATION_FAILED", "RESERVATION_RELEASED",
                "STOCK_MOVED", "STAFF_ATTACHMENT_UPLOADED", "STAFF_ATTACHMENT_DELETED", "TASK_REASSIGNED",
                "WAREHOUSE_UPDATED", "LOCATION_CREATED", "STAFF_MEMBER_UPDATED", "STAFF_ROLE_CHANGED",
                "STAFF_PASSWORD_RESET", "STAFF_ABSENCE_RECORDED", "STAFF_KEYCLOAK_SYNC_FAILED",
                "SELLER_APPLICATION_APPROVED", "SELLER_PROVISIONING_RETRIED", "SELLER_PROVISIONING_FAILED",
                "SOME_FUTURE_ACTION");
        for (String action : hidden) {
            entry().action(action).save();
        }
        UUID shipped = entry().action("ORDER_SHIPPED").save();

        list(token(), "resourceId", orderId)
                .andExpect(jsonPath("$.content[*].id", contains(strings(shipped))))
                .andExpect(jsonPath("$.page.totalElements").value(1));
        list(token()).andExpect(jsonPath("$.page.totalElements").value(1));
        // A1: filtering for a hidden action says nothing about whether it happened
        for (String action : hidden) {
            list(token(), "action", action)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content", empty()))
                    .andExpect(jsonPath("$.page.totalElements").value(0));
        }
    }

    /** UC-ACTIVITY-002 AC and BR-1: another seller's entries and entries without a seller never appear. */
    @Test
    void onlyEntriesOfTheOwnSeller() throws Exception {
        UUID own = entry().save();
        entry().seller(UUID.randomUUID()).save();
        entry().seller(null).save();

        list(token(), "resourceId", orderId)
                .andExpect(jsonPath("$.content[*].id", contains(strings(own))))
                .andExpect(jsonPath("$.page.totalElements").value(1));
    }

    /**
     * UC-ACTIVITY-002 authorization: the seller comes from the token. Parameters of the staff view are unknown here
     * and do not filter, so they cannot be used to probe for sellers, staff or warehouses.
     */
    @Test
    void staffFiltersAndForeignSellerIdAreIgnored() throws Exception {
        UUID other = UUID.randomUUID();
        UUID own = entry().save();
        entry().seller(other).save();

        for (String[] parameter : List.of(new String[] {"sellerId", other.toString()},
                new String[] {"actorId", "nobody"}, new String[] {"warehouseId", UUID.randomUUID().toString()})) {
            list(token(), "resourceId", orderId, parameter[0], parameter[1])
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[*].id", contains(strings(own))))
                    .andExpect(jsonPath("$.page.totalElements").value(1));
        }
    }

    /** UC-ACTIVITY-002 AC: a system action shows SYSTEM; staff show their role only; unknown values stay hidden. */
    @Test
    void actorsAppearAsRolesOnly() throws Exception {
        entry().at(T0).actor("system:fulfillment-service").roles("SYSTEM")
                .action("FULFILLMENT_ORDER_PUT_ON_HOLD").save();
        entry().at(T0.plusSeconds(1)).roles("ADMIN", "WAREHOUSE_MANAGER").save();
        entry().at(T0.plusSeconds(2)).roles("SELLER").save();
        entry().at(T0.plusSeconds(3)).roles("Jane Doe", "WAREHOUSE_WORKER").save();
        entry().at(T0.plusSeconds(4)).roles().save();

        list(token(), "resourceId", orderId, "sort", "occurredAt,asc")
                .andExpect(jsonPath("$.content[0].actorRoles", contains("SYSTEM")))
                .andExpect(jsonPath("$.content[1].actorRoles", contains("ADMIN", "WAREHOUSE_MANAGER")))
                .andExpect(jsonPath("$.content[2].actorRoles", contains("SELLER")))
                .andExpect(jsonPath("$.content[3].actorRoles", contains("WAREHOUSE_WORKER")))
                .andExpect(jsonPath("$.content[4].actorRoles", empty()));
    }

    /** UC-ACTIVITY-002 main flow 2: the history stays when the resource is gone, there is no lookup of it. */
    @Test
    void historyOfADeletedResourceStays() throws Exception {
        UUID uploaded = entry().action("ATTACHMENT_UPLOADED").type("ATTACHMENT").roles("SELLER").save();
        UUID deleted = entry().action("ATTACHMENT_DELETED").type("ATTACHMENT").roles("SELLER")
                .at(T0.plusSeconds(1)).save();

        list(token(), "resourceType", "ATTACHMENT", "resourceId", orderId)
                .andExpect(jsonPath("$.content[*].id", contains(strings(deleted, uploaded))));
    }

    /** UC-ACTIVITY-002 trigger and BR-6: filters combine with AND; occurredFrom inclusive, occurredTo exclusive. */
    @Test
    void filtersByResourceActionAndRange() throws Exception {
        entry().at(T0.minusMillis(1)).save();
        UUID atFrom = entry().at(T0).save();
        UUID otherAction = entry().at(T0.plusSeconds(1)).action("ORDER_PACKED").save();
        UUID otherType = entry().at(T0.plusSeconds(2)).type("PRODUCT").save();
        entry().at(T0.plusSeconds(60)).save();
        String[] range = {"occurredFrom", "2026-04-01T10:00:00Z", "occurredTo", "2026-04-01T10:01:00Z"};

        list(token(), range).andExpect(jsonPath("$.content[*].id", contains(strings(otherType, otherAction, atFrom))));
        list(token(), with(range, "resourceType", "FULFILLMENT_ORDER", "action", "ORDER_PICKED"))
                .andExpect(jsonPath("$.content[*].id", contains(strings(atFrom))));
        list(token(), with(range, "resourceType", "PRODUCT"))
                .andExpect(jsonPath("$.content[*].id", contains(strings(otherType))));
        list(token(), with(range, "action", "", "resourceType", ""))
                .andExpect(jsonPath("$.page.totalElements").value(3));
    }

    /** UC-ACTIVITY-002 BR-5, A2 and A3: newest first, ties by ID, pages of 20 with exact totals. */
    @Test
    void sortsByOccurredAtAndPaginates() throws Exception {
        List<UUID> oldestFirst = new ArrayList<>();
        for (int i = 0; i < 23; i++) {
            // pairs with the same time, so the ID decides
            oldestFirst.add(entry().at(T0.plusSeconds(i / 2)).id(new UUID(seller.getMostSignificantBits(), i))
                    .save());
        }
        // hidden entries in between must neither count nor shorten a page
        entry().at(T0.plusSeconds(1)).action("INVENTORY_RESERVED").save();
        List<String> newestFirst = oldestFirst.reversed().stream().map(UUID::toString).toList();

        assertThat(ids(list(token())
                .andExpect(jsonPath("$.page.size").value(20))
                .andExpect(jsonPath("$.page.totalElements").value(23))
                .andExpect(jsonPath("$.page.totalPages").value(2))))
                .isEqualTo(newestFirst.subList(0, 20));
        assertThat(ids(list(token(), "page", "1").andExpect(jsonPath("$.page.totalElements").value(23))))
                .isEqualTo(newestFirst.subList(20, 23));
        assertThat(ids(list(token(), "sort", "occurredAt,asc", "size", "100")))
                .isEqualTo(oldestFirst.stream().map(UUID::toString).toList());
        list(token(), "page", "9")
                .andExpect(jsonPath("$.content", empty()))
                .andExpect(jsonPath("$.page.totalElements").value(23));
    }

    /** UC-ACTIVITY-002 E1 and the validation table. */
    @ParameterizedTest
    @CsvSource({
            "resourceType,product", "resourceType,A-B", "action,order_shipped", "action,1X",
            "occurredFrom,yesterday", "occurredTo,2026-04-01", "occurredFrom,+1000000000-01-01T00:00:00Z",
            "page,-1", "page,21474837", "size,0", "size,101",
            "sort,recordedAt", "sort,actorId", "sort,warehouseId", "sort,'occurredAt,up'"
    })
    void invalidQueryParameterIs400(String name, String value) throws Exception {
        expectProblem(list(token(), name, value), 400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.errors[0].field").value(name));
    }

    /** UC-ACTIVITY-002 validation: resourceId has at most 100 characters; no text filter takes U+0000. */
    @ParameterizedTest
    @ValueSource(strings = {"resourceType", "resourceId", "action"})
    void nulCharacterAndTooLongResourceIdAre400(String name) throws Exception {
        expectProblem(list(token(), name, "A\0B"), 400, "VALIDATION_FAILED");
        list(token(), "resourceId", "a".repeat(100)).andExpect(status().isOk());
        expectProblem(list(token(), "resourceId", "a".repeat(101)), 400, "VALIDATION_FAILED");
    }

    /** UC-ACTIVITY-002 AC and E2: every role but SELLER is 403, also an admin who carries SELLER too. */
    @Test
    void onlySellersMayRead() throws Exception {
        for (List<String> roles : List.of(List.of(Roles.ADMIN), List.of(Roles.WAREHOUSE_MANAGER),
                List.of(Roles.WAREHOUSE_WORKER), List.of(Roles.SERVICE), List.<String>of(),
                List.of(Roles.ADMIN, Roles.SELLER))) {
            String token = "Bearer " + TestTokens.token(TestTokens.USER_ID.toString(), roles,
                    roles.contains(Roles.SELLER) ? seller.toString() : null, null);
            expectProblem(list(token), 403, "ACCESS_DENIED");
        }
        expectProblem(mvc.perform(get(PATH)), 401, "UNAUTHENTICATED");
        expectProblem(list("Bearer not-a-token"), 401, "UNAUTHENTICATED");
        // a seller token without a seller has no tenant and is not accepted at all
        expectProblem(list("Bearer " + TestTokens.token(TestTokens.USER_ID.toString(), List.of(Roles.SELLER), null,
                null)), 401, "UNAUTHENTICATED");
    }

    private String token() {
        return "Bearer " + TestTokens.token(TestTokens.USER_ID.toString(), List.of(Roles.SELLER), seller.toString(),
                null);
    }

    private ResultActions list(String token, String... parameters) throws Exception {
        var request = get(PATH).header(HttpHeaders.AUTHORIZATION, token);
        for (int i = 0; i < parameters.length; i += 2) {
            request.param(parameters[i], parameters[i + 1]);
        }
        return mvc.perform(request);
    }

    private static String[] with(String[] base, String... more) {
        var all = new ArrayList<>(List.of(base));
        all.addAll(List.of(more));
        return all.toArray(String[]::new);
    }

    private static ResultActions expectProblem(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code));
    }

    private static List<String> ids(ResultActions result) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.content[*].id");
    }

    private static String[] strings(UUID... ids) {
        return Arrays.stream(ids).map(UUID::toString).toArray(String[]::new);
    }

    private Entry entry() {
        return new Entry();
    }

    /** Stored the way the listener stores it: an allowlisted action on the test's order, done by a worker. */
    private final class Entry {
        private UUID id = UUID.randomUUID();
        private String actor = "user-1";
        private List<String> roles = List.of("WAREHOUSE_WORKER");
        private UUID owner = seller;
        private UUID warehouse;
        private String action = "ORDER_PICKED";
        private String type = "FULFILLMENT_ORDER";
        private Instant occurredAt = T0;
        private String traceId;
        private String details = "{}";

        Entry id(UUID value) {
            id = value;
            return this;
        }

        Entry actor(String value) {
            actor = value;
            return this;
        }

        Entry roles(String... values) {
            roles = List.of(values);
            return this;
        }

        Entry seller(UUID value) {
            owner = value;
            return this;
        }

        Entry warehouse(UUID value) {
            warehouse = value;
            return this;
        }

        Entry action(String value) {
            action = value;
            return this;
        }

        Entry type(String value) {
            type = value;
            return this;
        }

        Entry at(Instant value) {
            occurredAt = value;
            return this;
        }

        Entry traceId(String value) {
            traceId = value;
            return this;
        }

        Entry details(String value) {
            details = value;
            return this;
        }

        UUID save() {
            assertThat(entries.insertIfAbsent(new NewAuditEntry(id, UUID.randomUUID(), "audit.AuditRecorded.v1",
                    "/inventory-service", actor, roles, owner, warehouse, action, type, orderId, occurredAt,
                    traceId, details, occurredAt.plusSeconds(1)))).isTrue();
            return id;
        }
    }
}
