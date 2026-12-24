package com.wfp.activity.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.wfp.activity.common.security.Roles;
import com.wfp.activity.support.IntegrationTestBase;
import com.wfp.activity.support.TestTokens;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * UC-ACTIVITY-007: list, unread count, mark read and mark all read. Every test uses its own random users, sellers
 * and warehouses; role audiences are shared by nature, so the table is emptied first.
 */
class NotificationApiIntegrationTest extends IntegrationTestBase {

    private static final String BASE = "/api/v1/notifications";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;

    private final UUID sellerId = UUID.randomUUID();
    private final UUID warehouseA = UUID.randomUUID();
    private final UUID warehouseB = UUID.randomUUID();

    @BeforeEach
    void emptyTables() {
        jdbc.sql("DELETE FROM notification").update();
    }

    // --- callers

    private record Caller(UUID userId, String token) {
    }

    private static Caller caller(List<String> roles, UUID seller, List<UUID> warehouses) {
        UUID userId = UUID.randomUUID();
        return new Caller(userId, "Bearer " + TestTokens.token(userId.toString(), roles,
                seller == null ? null : seller.toString(),
                warehouses == null ? null : warehouses.stream().map(UUID::toString).toList()));
    }

    private Caller seller() {
        return caller(List.of(Roles.SELLER), sellerId, null);
    }

    private static Caller roleless() {
        return caller(List.of(), null, null);
    }

    private static Caller admin() {
        return caller(List.of(Roles.ADMIN), null, null);
    }

    // --- data

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    private UUID insert(String type, String audienceType, UUID userId, UUID seller, String role, UUID warehouse,
                        Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO notification (id, dedup_key, type, audience_type, audience_user_id, audience_seller_id,
                    audience_role, audience_warehouse_id, title, body, occurred_at, created_at)
                VALUES (:id, :key, :type, :audienceType, CAST(:user AS uuid), CAST(:seller AS uuid), :role,
                    CAST(:warehouse AS uuid), 'Title', 'Body', :at, :at)
                """)
                .param("id", id).param("key", id + ":" + type).param("type", type)
                .param("audienceType", audienceType)
                .param("user", userId).param("seller", seller).param("role", role).param("warehouse", warehouse)
                .param("at", createdAt.atOffset(ZoneOffset.UTC)).update();
        return id;
    }

    private UUID toUser(UUID userId) {
        return insert("SELLER_APPLICATION_REJECTED", "USER", userId, null, null, null, T0);
    }

    private UUID toSeller(UUID seller) {
        return insert("LOW_STOCK", "SELLER", null, seller, null, null, T0);
    }

    private UUID toRole(String role) {
        return insert("SELLER_APPLICATION_SUBMITTED", "ROLE", null, null, role, null, T0);
    }

    private UUID toWarehouseRole(UUID warehouse, String role) {
        return insert("TASK_WITHOUT_WORKER", "WAREHOUSE_ROLE", null, null, role, warehouse, T0);
    }

    // --- calls

    private ResultActions call(MockHttpServletRequestBuilder request, Caller caller) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, caller.token()));
    }

    private void expectVisible(Caller caller, UUID... ids) throws Exception {
        var matcher = ids.length == 0 ? empty()
                : containsInAnyOrder(java.util.Arrays.stream(ids).map(UUID::toString).toArray());
        call(get(BASE), caller).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].id", matcher))
                .andExpect(jsonPath("$.page.totalElements").value(ids.length));
        expectUnread(caller, ids.length);
    }

    private void expectUnread(Caller caller, int count) throws Exception {
        call(get(BASE + "/unread-count"), caller).andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(count));
    }

    private ResultActions markRead(Caller caller, UUID id) throws Exception {
        return call(post(BASE + "/" + id + "/mark-read"), caller);
    }

    private ResultActions markAllRead(Caller caller) throws Exception {
        return call(post(BASE + "/mark-all-read"), caller);
    }

    private void expectNotFound(Caller caller, UUID id) throws Exception {
        markRead(caller, id).andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        assertThat(jdbc.sql("SELECT count(*) FROM notification_read WHERE notification_id = ?").param(id)
                .query(Long.class).single()).isZero();
    }

    // --- audiences

    /** AC: a seller sees their seller's and their own user notifications, not another seller's. */
    @Test
    void userAndSellerAudiences() throws Exception {
        Caller me = seller();
        UUID mine = toUser(me.userId());
        UUID ourSeller = toSeller(sellerId);
        UUID otherUser = toUser(UUID.randomUUID());
        UUID otherSeller = toSeller(UUID.randomUUID());

        expectVisible(me, mine, ourSeller);
        expectNotFound(me, otherUser);
        expectNotFound(me, otherSeller);
    }

    /** Role audience; AC: an Admin sees SELLER_APPLICATION_SUBMITTED but not seller notifications (BR-2). */
    @Test
    void roleAudience() throws Exception {
        UUID admins = toRole(Roles.ADMIN);
        UUID sellers = toRole(Roles.SELLER);
        UUID someSeller = toSeller(sellerId);
        UUID ofAWarehouse = toWarehouseRole(warehouseA, Roles.WAREHOUSE_MANAGER);

        Caller admin = admin();
        expectVisible(admin, admins);
        expectNotFound(admin, sellers);
        expectNotFound(admin, someSeller);
        expectNotFound(admin, ofAWarehouse);
        expectVisible(seller(), sellers, someSeller);
    }

    /** AC: a manager of warehouse A sees TASK_WITHOUT_WORKER of A but not of B. */
    @Test
    void warehouseRoleAudience() throws Exception {
        UUID inA = toWarehouseRole(warehouseA, Roles.WAREHOUSE_MANAGER);
        UUID inB = toWarehouseRole(warehouseB, Roles.WAREHOUSE_MANAGER);
        Caller manager = caller(List.of(Roles.WAREHOUSE_MANAGER), null, List.of(warehouseA));

        expectVisible(manager, inA);
        expectNotFound(manager, inB);
        expectVisible(caller(List.of(Roles.WAREHOUSE_MANAGER), null, List.of(warehouseA, warehouseB)), inA, inB);

        Caller worker = caller(List.of(Roles.WAREHOUSE_WORKER), null, List.of(warehouseA));
        expectVisible(worker);
        expectNotFound(worker, inA);
    }

    /** A missing or empty warehouse_ids claim gives no warehouse notifications (ADR-0017). */
    @ParameterizedTest
    @ValueSource(strings = {Roles.WAREHOUSE_MANAGER, Roles.WAREHOUSE_WORKER})
    void staffWithoutWarehouses_seeOnlyUserAndRoleNotifications(String role) throws Exception {
        UUID warehouse = toWarehouseRole(warehouseA, role);
        UUID forRole = toRole(role);
        for (List<UUID> claim : java.util.Arrays.asList(null, List.<UUID>of())) {
            Caller staff = caller(List.of(role), null, claim);
            UUID mine = toUser(staff.userId());
            expectVisible(staff, forRole, mine);
            expectNotFound(staff, warehouse);
        }
    }

    /**
     * A seller token without seller_id is rejected for every endpoint of the service (JwtAuthConverter); it must not
     * fall back to anything. With the ADMIN role such a token is valid and simply has no seller audience.
     */
    @Test
    void sellerWithoutSellerId() throws Exception {
        toSeller(sellerId);
        Caller broken = caller(List.of(Roles.SELLER), null, null);
        call(get(BASE), broken).andExpect(status().isUnauthorized());
        call(get(BASE + "/unread-count"), broken).andExpect(status().isUnauthorized());
        markAllRead(broken).andExpect(status().isUnauthorized());

        expectVisible(caller(List.of(Roles.SELLER, Roles.ADMIN), null, null));
    }

    /** AC: a role-less (rejected) applicant lists and marks their rejection; claims do not widen it (TL-10, BR-1). */
    @Test
    void rolelessApplicant_listsAndMarksTheirNotification() throws Exception {
        Caller applicant = caller(List.of(), sellerId, List.of(warehouseA));
        UUID rejected = toUser(applicant.userId());
        UUID ofSeller = toSeller(sellerId);
        toRole(Roles.ADMIN);
        toWarehouseRole(warehouseA, Roles.WAREHOUSE_MANAGER);

        expectVisible(applicant, rejected);
        expectNotFound(applicant, ofSeller);
        markRead(applicant, rejected).andExpect(status().isOk()).andExpect(jsonPath("$.read").value(true));
        expectUnread(applicant, 0);
        markAllRead(applicant).andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(0));
    }

    /** BR-1: request parameters cannot widen the audience. */
    @Test
    void parametersDoNotWidenTheAudience() throws Exception {
        UUID other = UUID.randomUUID();
        toSeller(other);
        call(get(BASE).param("sellerId", other.toString()).param("userId", other.toString()), seller())
                .andExpect(jsonPath("$.content", empty()));
    }

    // --- list

    @Test
    void itemsHaveTheFieldsOfTheUseCase() throws Exception {
        Caller me = seller();
        UUID id = toSeller(sellerId);
        UUID product = UUID.randomUUID();
        jdbc.sql("UPDATE notification SET link_resource_type = 'PRODUCT', link_resource_id = ?").param(product).update();

        call(get(BASE), me).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(id.toString()))
                .andExpect(jsonPath("$.content[0].type").value("LOW_STOCK"))
                .andExpect(jsonPath("$.content[0].title").value("Title"))
                .andExpect(jsonPath("$.content[0].body").value("Body"))
                .andExpect(jsonPath("$.content[0].linkResourceType").value("PRODUCT"))
                .andExpect(jsonPath("$.content[0].linkResourceId").value(product.toString()))
                .andExpect(jsonPath("$.content[0].occurredAt").value("2026-12-01T10:00:00.000Z"))
                .andExpect(jsonPath("$.content[0].createdAt").value("2026-12-01T10:00:00.000Z"))
                .andExpect(jsonPath("$.content[0].read").value(false))
                .andExpect(jsonPath("$.content[0].readAt").doesNotExist())
                .andExpect(jsonPath("$.page.size").value(20))
                .andExpect(jsonPath("$.page.number").value(0));
    }

    /** BR-6: newest first across audiences, ties by ID, pages of at most 100. */
    @Test
    void sortedByCreatedAtDescendingThenId_andPaged() throws Exception {
        Caller me = seller();
        UUID oldest = insert("LOW_STOCK", "SELLER", null, sellerId, null, null, T0);
        UUID newest = insert("SELLER_APPLICATION_APPROVED", "USER", me.userId(), null, null, null, T0.plusSeconds(60));
        UUID tie1 = insert("LOW_STOCK", "SELLER", null, sellerId, null, null, T0.plusSeconds(30));
        UUID tie2 = insert("SELLER_APPLICATION_APPROVED", "USER", me.userId(), null, null, null, T0.plusSeconds(30));
        // PostgreSQL orders uuids byte-wise, which is the order of their text form
        List<String> ties = java.util.stream.Stream.of(tie1.toString(), tie2.toString())
                .sorted(java.util.Comparator.reverseOrder()).toList();

        call(get(BASE), me).andExpect(jsonPath("$.content[*].id",
                contains(newest.toString(), ties.get(0), ties.get(1), oldest.toString())));
        call(get(BASE).param("size", "2").param("page", "1"), me)
                .andExpect(jsonPath("$.content[*].id", contains(ties.get(1), oldest.toString())))
                .andExpect(jsonPath("$.page.totalElements").value(4))
                .andExpect(jsonPath("$.page.totalPages").value(2));
        call(get(BASE).param("page", "21474836").param("size", "100"), me)
                .andExpect(status().isOk()).andExpect(jsonPath("$.content", empty()));
    }

    /** AC: read=false returns only notifications without a read mark of the caller. */
    @Test
    void readFilter() throws Exception {
        Caller me = seller();
        Caller colleague = seller();
        UUID read = toSeller(sellerId);
        UUID unread = toSeller(sellerId);
        markRead(me, read).andExpect(status().isOk());

        call(get(BASE).param("read", "false"), me)
                .andExpect(jsonPath("$.content[*].id", contains(unread.toString())))
                .andExpect(jsonPath("$.page.totalElements").value(1));
        call(get(BASE).param("read", "true"), me)
                .andExpect(jsonPath("$.content[*].id", contains(read.toString())))
                .andExpect(jsonPath("$.content[0].read").value(true))
                .andExpect(jsonPath("$.content[0].readAt").exists())
                .andExpect(jsonPath("$.page.totalElements").value(1));
        // the colleague's state is their own
        call(get(BASE).param("read", "true"), colleague).andExpect(jsonPath("$.content", empty()));
        call(get(BASE).param("read", "false"), colleague).andExpect(jsonPath("$.page.totalElements").value(2));
    }

    // --- mark read

    /** AC: unread-count decreases by one; marking again returns 200 without change (A1, A2). */
    @Test
    void markRead_isPerUserAndIdempotent() throws Exception {
        Caller me = seller();
        Caller colleague = seller();
        UUID first = toSeller(sellerId);
        toSeller(sellerId);
        expectUnread(me, 2);

        String readAt = JsonPath.read(markRead(me, first).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(first.toString()))
                .andExpect(jsonPath("$.read").value(true))
                .andReturn().getResponse().getContentAsString(), "$.readAt");
        expectUnread(me, 1);
        markRead(me, first).andExpect(status().isOk()).andExpect(jsonPath("$.readAt").value(readAt));
        expectUnread(me, 1);
        expectUnread(colleague, 2);
    }

    /** E1: unknown (or purged) ID. */
    @Test
    void markRead_unknownId_is404() throws Exception {
        expectNotFound(seller(), UUID.randomUUID());
    }

    // --- mark all read

    /** AC: unreadCount 0 for the caller, still unread for another user of the same audience. */
    @Test
    void markAllRead_marksOnlyTheCallersView() throws Exception {
        Caller me = seller();
        Caller colleague = seller();
        UUID already = toSeller(sellerId);
        toSeller(sellerId);
        toUser(me.userId());
        UUID foreign = toSeller(UUID.randomUUID());
        markRead(me, already);
        String readAt = JsonPath.read(markRead(me, already).andReturn().getResponse().getContentAsString(), "$.readAt");

        markAllRead(me).andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(0));
        markAllRead(me).andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(0));

        expectUnread(me, 0);
        call(get(BASE).param("read", "false"), me).andExpect(jsonPath("$.content", empty()));
        markRead(me, already).andExpect(jsonPath("$.readAt").value(readAt));
        expectUnread(colleague, 2);
        assertThat(jdbc.sql("SELECT count(*) FROM notification_read WHERE notification_id = ?").param(foreign)
                .query(Long.class).single()).isZero();
    }

    /**
     * A3: a notification that commits while mark-all-read is running stays unread, and the returned count says so.
     * The other connection holds an uncommitted read mark of the same user, so mark-all-read blocks in its insert;
     * meanwhile a new notification is committed.
     */
    @Test
    void markAllRead_notificationArrivingMeanwhileStaysUnread() throws Exception {
        Caller me = seller();
        UUID existing = toSeller(sellerId);
        CompletableFuture<ResultActions> running;
        UUID late;
        try (Connection blocker = DriverManager.getConnection(postgresUrl(), "activity_app", "app")) {
            blocker.setAutoCommit(false);
            try (var insert = blocker.prepareStatement(
                    "INSERT INTO notification_read (user_id, notification_id) VALUES (?, ?)")) {
                insert.setObject(1, me.userId());
                insert.setObject(2, existing);
                insert.executeUpdate();
            }
            running = markAllReadInBackground(me);
            awaitBlockedReadMarkInsert();
            late = toSeller(sellerId);
            blocker.commit();
        }

        running.get(30, TimeUnit.SECONDS).andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(1));
        expectUnread(me, 1);
        call(get(BASE).param("read", "false"), me).andExpect(jsonPath("$.content[*].id", contains(late.toString())));
    }

    /** The retention purge (UC-ACTIVITY-008) deleting a notification at the same time must not fail the call. */
    @Test
    void markAllRead_skipsANotificationDeletedMeanwhile() throws Exception {
        Caller me = seller();
        UUID purged = toSeller(sellerId);
        toSeller(sellerId);
        CompletableFuture<ResultActions> running;
        try (Connection purge = DriverManager.getConnection(postgresUrl(), "activity_app", "app")) {
            purge.setAutoCommit(false);
            try (var delete = purge.prepareStatement("DELETE FROM notification WHERE id = ?")) {
                delete.setObject(1, purged);
                delete.executeUpdate();
            }
            running = markAllReadInBackground(me);
            awaitBlockedReadMarkInsert();
            purge.commit();
        }

        running.get(30, TimeUnit.SECONDS).andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(0));
    }

    private CompletableFuture<ResultActions> markAllReadInBackground(Caller caller) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return markAllRead(caller);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private void awaitBlockedReadMarkInsert() {
        org.awaitility.Awaitility.await().atMost(30, TimeUnit.SECONDS).until(() -> jdbc.sql("""
                SELECT count(*) FROM pg_stat_activity
                WHERE wait_event_type = 'Lock' AND query LIKE 'INSERT INTO notification_read%'
                """).query(Long.class).single() == 1);
    }

    // --- errors

    /** E2: invalid read value, page/size or UUID. */
    @Test
    void invalidParameters_are400() throws Exception {
        Caller me = seller();
        for (String[] parameter : new String[][] {{"read", "yes"}, {"read", "TRUE"}, {"size", "101"}, {"size", "0"},
                {"page", "-1"}, {"page", "21474837"}, {"page", "x"}}) {
            call(get(BASE).param(parameter[0], parameter[1]), me)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.errors[0].field").value(parameter[0]));
        }
        call(post(BASE + "/not-a-uuid/mark-read"), me)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[0].field").value("notificationId"));
    }

    /** E3 and wrong role: the technical role of other services is not a user. */
    @Test
    void anonymousGets401_andServiceRoleGets403_onEveryEndpoint() throws Exception {
        Caller service = caller(List.of(Roles.SERVICE), null, null);
        String mark = BASE + "/" + UUID.randomUUID() + "/mark-read";
        for (var request : List.of(get(BASE), get(BASE + "/unread-count"), post(mark), post(BASE + "/mark-all-read"))) {
            mvc.perform(request).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        }
        for (var request : List.of(get(BASE), get(BASE + "/unread-count"), post(mark), post(BASE + "/mark-all-read"))) {
            call(request, service).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        }
    }

    /** Database rules of the model: one notification per dedup key, exactly the columns of the audience type. */
    @Test
    void databaseRejectsInconsistentRows() {
        for (var row : List.<Runnable>of(
                () -> insert("LOW_STOCK", "SELLER", UUID.randomUUID(), sellerId, null, null, T0),
                () -> insert("LOW_STOCK", "SELLER", null, null, null, null, T0),
                () -> insert("TASK_WITHOUT_WORKER", "WAREHOUSE_ROLE", null, null, "SELLER", warehouseA, T0),
                () -> insert("NO_SUCH_TYPE", "ROLE", null, null, "ADMIN", null, T0))) {
            org.assertj.core.api.Assertions.assertThatThrownBy(row::run)
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
    }
}
