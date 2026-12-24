package com.wfp.activity.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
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
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * UC-ACTIVITY-003, the staff view of the audit log. The table is append-only and shared with the other tests, so
 * every test reads only its own entries: it filters by a resource ID, an actor or a time window of its own.
 */
class OpsAuditEntryIntegrationTest extends IntegrationTestBase {

    private static final String PATH = "/api/v1/ops/audit-entries";
    private static final Instant T0 = Instant.parse("2026-03-01T10:00:00Z");

    private final UUID warehouseA = UUID.randomUUID();
    private final UUID warehouseB = UUID.randomUUID();
    private final String resourceId = UUID.randomUUID().toString();

    @Autowired MockMvc mvc;
    @Autowired AuditEntryRepository entries;

    /** UC-ACTIVITY-003 AC: an Admin sees entries of all warehouses and sellers (BR-1). */
    @Test
    void adminSeesAllWarehousesAndSellers() throws Exception {
        UUID inA = entry().warehouse(warehouseA).seller(UUID.randomUUID()).save();
        UUID inB = entry().warehouse(warehouseB).seller(UUID.randomUUID()).save();
        UUID none = entry().save();

        list(admin(), "resourceId", resourceId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].id", containsInAnyOrder(strings(inA, inB, none))))
                .andExpect(jsonPath("$.page.totalElements").value(3));
        for (UUID id : List.of(inA, inB, none)) {
            one(admin(), id).andExpect(status().isOk());
        }
    }

    /** UC-ACTIVITY-003 AC: a manager of A sees A and entries without a warehouse, not B (BR-2). */
    @Test
    void managerSeesOwnWarehouseAndEntriesWithoutWarehouse() throws Exception {
        // a window of its own instead of a field filter: nothing but the scope narrows the result
        Instant window = Instant.parse("1990-01-01T00:00:00Z");
        UUID inA = entry().warehouse(warehouseA).at(window).save();
        UUID inB = entry().warehouse(warehouseB).at(window.plusSeconds(1)).save();
        UUID none = entry().at(window.plusSeconds(2)).save();
        String[] range = {"occurredFrom", "1990-01-01T00:00:00Z", "occurredTo", "1990-01-02T00:00:00Z"};

        list(manager(warehouseA), range)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].id", contains(strings(none, inA))))
                .andExpect(jsonPath("$.page.totalElements").value(2));
        one(manager(warehouseA), inA).andExpect(status().isOk());
        one(manager(warehouseA), none).andExpect(status().isOk());
        list(manager(warehouseA, warehouseB), range)
                .andExpect(jsonPath("$.content[*].id", contains(strings(none, inB, inA))));
    }

    /** UC-ACTIVITY-003 AC and E1: an entry of warehouse B is 404 for a manager of A, like an unknown one. */
    @Test
    void managerGets404ForEntryOfAnotherWarehouse() throws Exception {
        UUID inB = entry().warehouse(warehouseB).save();

        expectProblem(one(manager(warehouseA), inB), 404, "RESOURCE_NOT_FOUND");
        expectProblem(one(admin(), UUID.randomUUID()), 404, "RESOURCE_NOT_FOUND");
    }

    /** UC-ACTIVITY-003 AC and A1: an empty or missing claim gives an empty page and 404, also without warehouse. */
    @Test
    void managerWithoutWarehousesSeesNothing() throws Exception {
        UUID inA = entry().warehouse(warehouseA).save();
        UUID none = entry().save();

        for (String token : List.of(manager(), bearer(List.of(Roles.WAREHOUSE_MANAGER), null))) {
            list(token).andExpect(status().isOk())
                    .andExpect(jsonPath("$.content", empty()))
                    .andExpect(jsonPath("$.page.totalElements").value(0))
                    .andExpect(jsonPath("$.page.totalPages").value(0));
            list(token, "resourceId", resourceId, "page", "3").andExpect(jsonPath("$.page.totalElements").value(0));
            list(token, "warehouseId", warehouseA.toString()).andExpect(jsonPath("$.content", empty()));
            expectProblem(one(token, inA), 404, "RESOURCE_NOT_FOUND");
            expectProblem(one(token, none), 404, "RESOURCE_NOT_FOUND");
        }
    }

    /** UC-ACTIVITY-003 A2 and main flow 2: the warehouseId filter is intersected with the claim. */
    @Test
    void warehouseFilterIsIntersectedWithScope() throws Exception {
        UUID inA = entry().warehouse(warehouseA).save();
        UUID inB = entry().warehouse(warehouseB).save();
        entry().save();

        list(manager(warehouseA), "resourceId", resourceId, "warehouseId", warehouseB.toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", empty()))
                .andExpect(jsonPath("$.page.totalElements").value(0));
        // an explicit warehouse leaves out the entries without one
        list(manager(warehouseA), "resourceId", resourceId, "warehouseId", warehouseA.toString())
                .andExpect(jsonPath("$.content[*].id", contains(strings(inA))));
        list(admin(), "resourceId", resourceId, "warehouseId", warehouseB.toString())
                .andExpect(jsonPath("$.content[*].id", contains(strings(inB))));
    }

    /** ADR-0017: ADMIN wins over a manager role; the claim does not narrow it. */
    @Test
    void adminWhoIsAlsoManagerIsUnrestricted() throws Exception {
        entry().warehouse(warehouseB).save();

        list(bearer(List.of(Roles.ADMIN, Roles.WAREHOUSE_MANAGER), List.of(warehouseA)), "resourceId", resourceId)
                .andExpect(jsonPath("$.content", hasSize(1)));
    }

    /** UC-ACTIVITY-003 AC, main flow 3 and 4, TL-20: list items and the detail carry every field and details. */
    @Test
    void listAndDetailReturnTheFullEntry() throws Exception {
        UUID seller = UUID.randomUUID();
        UUID id = entry().warehouse(warehouseA).seller(seller).traceId("4bf92f3577b34da6a3ce929d0e0e4736")
                .details("{\"old\": null, \"quantity\": 12345678901234567890.10, \"lines\": [{\"sku\": \"A\"}]}")
                .save();

        String inList = list(admin(), "resourceId", resourceId).andReturn().getResponse().getContentAsString();
        String detail = one(admin(), id)
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.eventId").isString())
                .andExpect(jsonPath("$.source").value("/inventory-service"))
                .andExpect(jsonPath("$.actorId").value("user-1"))
                .andExpect(jsonPath("$.actorRoles", contains("WAREHOUSE_WORKER")))
                .andExpect(jsonPath("$.sellerId").value(seller.toString()))
                .andExpect(jsonPath("$.warehouseId").value(warehouseA.toString()))
                .andExpect(jsonPath("$.action").value("STOCK_ADJUSTED"))
                .andExpect(jsonPath("$.resourceType").value("FULFILLMENT_ORDER"))
                .andExpect(jsonPath("$.resourceId").value(resourceId))
                .andExpect(jsonPath("$.occurredAt").value("2026-03-01T10:00:00.000Z"))
                .andExpect(jsonPath("$.recordedAt").value("2026-03-01T10:00:01.000Z"))
                .andExpect(jsonPath("$.traceId").value("4bf92f3577b34da6a3ce929d0e0e4736"))
                .andExpect(jsonPath("$.details.lines[0].sku").value("A"))
                .andReturn().getResponse().getContentAsString();

        // as stored: the null member stays and the number keeps every digit
        assertThat(detail).contains("\"old\": null").contains("12345678901234567890.10");
        assertThat(JsonPath.<Map<String, Object>>read(inList, "$.content[0]"))
                .isEqualTo(JsonPath.<Map<String, Object>>read(detail, "$"));
    }

    /** #208 and UC-ACTIVITY-001 A4: no roles is an empty list, not a missing field; absent optionals are omitted. */
    @Test
    void entryWithoutRolesAndOptionalValues() throws Exception {
        UUID id = entry().roles().save();

        for (ResultActions result : List.of(one(admin(), id), one(manager(warehouseA), id))) {
            result.andExpect(status().isOk())
                    .andExpect(jsonPath("$.actorRoles", empty()))
                    .andExpect(jsonPath("$.details").isMap())
                    .andExpect(jsonPath("$.sellerId").doesNotExist())
                    .andExpect(jsonPath("$.warehouseId").doesNotExist())
                    .andExpect(jsonPath("$.traceId").doesNotExist());
        }
        list(admin(), "resourceId", resourceId).andExpect(jsonPath("$.content[0].actorRoles", empty()));
    }

    /** UC-ACTIVITY-003 AC and A3: actorId returns only that actor, also a system actor. */
    @Test
    void filtersByActor() throws Exception {
        String system = "system:" + UUID.randomUUID();
        UUID bySystem = entry().actor(system).save();
        entry().actor("user-2").save();

        list(admin(), "actorId", system)
                .andExpect(jsonPath("$.content[*].id", contains(strings(bySystem))))
                .andExpect(jsonPath("$.content[0].actorId").value(system));
        // the scope still applies to a filtered list
        list(manager(warehouseA), "actorId", system).andExpect(jsonPath("$.content", hasSize(1)));
    }

    /** UC-ACTIVITY-003 trigger: sellerId, resourceType, resourceId and action, combined with AND. */
    @Test
    void filtersBySellerResourceAndAction() throws Exception {
        UUID seller = UUID.randomUUID();
        UUID wanted = entry().seller(seller).save();
        UUID otherAction = entry().seller(seller).action("ORDER_PICKED").save();
        UUID otherType = entry().seller(seller).type("PRODUCT").save();
        UUID otherSeller = entry().seller(UUID.randomUUID()).save();

        list(admin(), "sellerId", seller.toString())
                .andExpect(jsonPath("$.content[*].id", containsInAnyOrder(strings(wanted, otherAction, otherType))));
        list(admin(), "resourceType", "FULFILLMENT_ORDER", "resourceId", resourceId)
                .andExpect(jsonPath("$.content[*].id",
                        containsInAnyOrder(strings(wanted, otherAction, otherSeller))));
        list(admin(), "sellerId", seller.toString(), "action", "STOCK_ADJUSTED", "resourceType", "FULFILLMENT_ORDER")
                .andExpect(jsonPath("$.content[*].id", contains(strings(wanted))));
        list(admin(), "resourceId", resourceId, "action", "")
                .andExpect(jsonPath("$.content", hasSize(4)));
    }

    /** api-conventions section 6: occurredFrom is inclusive, occurredTo exclusive. */
    @Test
    void filtersByOccurredRange() throws Exception {
        entry().at(T0.minusMillis(1)).save();
        UUID atFrom = entry().at(T0).save();
        UUID inside = entry().at(T0.plusSeconds(30)).save();
        entry().at(T0.plusSeconds(60)).save();

        list(admin(), "resourceId", resourceId, "occurredFrom", "2026-03-01T10:00:00Z",
                "occurredTo", "2026-03-01T10:01:00Z")
                .andExpect(jsonPath("$.content[*].id", contains(strings(inside, atFrom))));
    }

    /** UC-ACTIVITY-003 main flow 3, BR-5: newest first, ties by ID, pages of 20 with exact counts. */
    @Test
    void sortsByOccurredAtAndPaginates() throws Exception {
        List<UUID> oldestFirst = new ArrayList<>();
        for (int i = 0; i < 23; i++) {
            // pairs with the same time, so the ID decides
            oldestFirst.add(entry().at(T0.plusSeconds(i / 2)).id(new UUID(warehouseA.getMostSignificantBits(), i))
                    .save());
        }
        List<String> newestFirst = oldestFirst.reversed().stream().map(UUID::toString).toList();

        assertThat(ids(list(admin(), "resourceId", resourceId)
                .andExpect(jsonPath("$.page.number").value(0))
                .andExpect(jsonPath("$.page.size").value(20))
                .andExpect(jsonPath("$.page.totalElements").value(23))
                .andExpect(jsonPath("$.page.totalPages").value(2))))
                .isEqualTo(newestFirst.subList(0, 20));
        assertThat(ids(list(admin(), "resourceId", resourceId, "page", "1")
                .andExpect(jsonPath("$.page.totalElements").value(23))))
                .isEqualTo(newestFirst.subList(20, 23));
        assertThat(ids(list(admin(), "resourceId", resourceId, "sort", "occurredAt,asc", "size", "100")))
                .isEqualTo(oldestFirst.stream().map(UUID::toString).toList());
        assertThat(ids(list(admin(), "resourceId", resourceId, "sort", "occurredAt,desc", "size", "5")
                .andExpect(jsonPath("$.page.totalElements").value(23))))
                .isEqualTo(newestFirst.subList(0, 5));
        list(admin(), "resourceId", resourceId, "page", "50")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", empty()))
                .andExpect(jsonPath("$.page.totalElements").value(23));
    }

    /** UC-ACTIVITY-003 AC, E2 and the validation table. */
    @ParameterizedTest
    @CsvSource({
            "sellerId,abc", "warehouseId,abc", "occurredFrom,yesterday", "occurredTo,2026-03-01",
            "occurredFrom,+1000000000-01-01T00:00:00Z", "occurredTo,-0001-01-01T00:00:00Z",
            "page,-1", "page,21474837", "page,abc", "size,0", "size,101",
            "sort,recordedAt", "sort,'occurredAt,up'", "sort,''"
    })
    void invalidQueryParameterIs400(String name, String value) throws Exception {
        expectProblem(list(admin(), name, value), 400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.errors[0].field").value(name));
    }

    @ParameterizedTest
    @ValueSource(strings = {"actorId", "resourceType", "resourceId", "action"})
    void nulCharacterInATextFilterIs400(String name) throws Exception {
        expectProblem(list(admin(), name, "a\0b"), 400, "VALIDATION_FAILED");
    }

    /** UC-ACTIVITY-003 validation: actorId has at most 255 characters; entryId is a UUID. */
    @Test
    void tooLongActorIdAndBadEntryIdAre400() throws Exception {
        list(admin(), "actorId", "a".repeat(255)).andExpect(status().isOk());
        expectProblem(list(admin(), "actorId", "a".repeat(256)), 400, "VALIDATION_FAILED");
        expectProblem(mvc.perform(get(PATH + "/abc").header(HttpHeaders.AUTHORIZATION, admin())),
                400, "VALIDATION_FAILED");
    }

    /** UC-ACTIVITY-003 AC, E3 and BR-3: workers and sellers are 403, no token 401. */
    @Test
    void workerAndSellerAre403AndAnonymousIs401() throws Exception {
        UUID id = entry().warehouse(TestTokens.WAREHOUSE_ID).save();

        for (String role : List.of(Roles.WAREHOUSE_WORKER, Roles.SELLER)) {
            expectProblem(list(TestTokens.bearer(role)), 403, "ACCESS_DENIED");
            expectProblem(one(TestTokens.bearer(role), id), 403, "ACCESS_DENIED");
        }
        expectProblem(mvc.perform(get(PATH)), 401, "UNAUTHENTICATED");
        expectProblem(mvc.perform(get(PATH + "/" + id)), 401, "UNAUTHENTICATED");
        expectProblem(list("Bearer not-a-token"), 401, "UNAUTHENTICATED");
    }

    /** UC-ACTIVITY-003 BR-4: there is no update or delete API. */
    @Test
    void entriesCannotBeChangedThroughTheApi() throws Exception {
        UUID id = entry().save();

        for (HttpMethod method : List.of(HttpMethod.PUT, HttpMethod.DELETE, HttpMethod.PATCH, HttpMethod.POST)) {
            mvc.perform(request(method, PATH + "/" + id).header(HttpHeaders.AUTHORIZATION, admin()))
                    .andExpect(status().isMethodNotAllowed());
        }
    }

    // --- requests ---------------------------------------------------------------------------------------------

    private ResultActions list(String token, String... params) throws Exception {
        var builder = get(PATH).header(HttpHeaders.AUTHORIZATION, token);
        for (int i = 0; i < params.length; i += 2) {
            builder.param(params[i], params[i + 1]);
        }
        return mvc.perform(builder);
    }

    private ResultActions one(String token, UUID id) throws Exception {
        return mvc.perform(get(PATH + "/" + id).header(HttpHeaders.AUTHORIZATION, token));
    }

    private static ResultActions expectProblem(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code));
    }

    private static List<String> ids(ResultActions result) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.content[*].id");
    }

    private static Object[] strings(UUID... ids) {
        return Arrays.stream(ids).map(UUID::toString).toArray();
    }

    private static String admin() {
        return TestTokens.bearer(Roles.ADMIN);
    }

    private static String manager(UUID... warehouses) {
        return bearer(List.of(Roles.WAREHOUSE_MANAGER), List.of(warehouses));
    }

    private static String bearer(List<String> roles, List<UUID> warehouses) {
        return "Bearer " + TestTokens.token(TestTokens.USER_ID.toString(), roles, null,
                warehouses == null ? null : warehouses.stream().map(UUID::toString).toList());
    }

    // --- entries ----------------------------------------------------------------------------------------------

    private Entry entry() {
        return new Entry();
    }

    /** Stored the way the listener stores it. */
    private final class Entry {
        private UUID id = UUID.randomUUID();
        private String actor = "user-1";
        private List<String> roles = List.of("WAREHOUSE_WORKER");
        private UUID seller;
        private UUID warehouse;
        private String action = "STOCK_ADJUSTED";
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
            seller = value;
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
                    "/inventory-service", actor, roles, seller, warehouse, action, type, resourceId, occurredAt,
                    traceId, details, occurredAt.plusSeconds(1)))).isTrue();
            return id;
        }
    }
}
