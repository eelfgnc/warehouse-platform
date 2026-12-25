package com.wfp.warehouse.task;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.common.util.Ids;
import com.wfp.warehouse.support.TestTokens;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import tools.jackson.databind.JsonNode;

/** UC-WAREHOUSE-025 (list and view tasks) against PostgreSQL. */
class TaskQueryIntegrationTest extends TaskApiTestBase {

    private static List<String> ids(Answer answer) {
        List<String> ids = new ArrayList<>();
        answer.body().path("content").forEach(t -> ids.add(t.path("id").asString()));
        return ids;
    }

    private void context(UUID task) {
        jdbc.sql("""
                        INSERT INTO task_source_context (source_type, source_id, source_number, seller_id,
                            warehouse_id, source_status, attributes, lines, last_event_at)
                        SELECT source_type, source_id, source_number, seller_id, warehouse_id, 'SUBMITTED',
                            '{"expectedArrivalDate":"2026-05-01","packageCount":2,"recipientName":"secret"}',
                            '[{"productId":"0198c3a0-0000-7000-8000-000000000009","sku":"A","quantity":3},
                              {"productId":"0198c3a0-0000-7000-8000-000000000008","sku":"B","quantity":4}]', now()
                        FROM task WHERE id = ?""")
                .param(task).update();
    }

    private void createdAt(UUID task, String instant) {
        jdbc.sql("UPDATE task SET created_at = CAST(? AS timestamptz) WHERE id = ?").params(instant, task).update();
    }

    @Test
    void uc025_ac1_aWorkerSeesOnlyTheTasksAssignedToThem() throws Exception {
        UUID warehouse = warehouse();
        UUID me = worker(warehouse);
        UUID other = worker(warehouse);
        UUID mine = task(warehouse, "ASSIGNED", me);
        UUID done = task(warehouse, "COMPLETED", me);
        UUID theirs = task(warehouse, "ASSIGNED", other);
        task(warehouse, "UNASSIGNED", null);

        Answer list = read(as(me), "/api/v1/tasks");
        assertThat(list.status()).isEqualTo(200);
        assertThat(ids(list)).containsExactlyInAnyOrder(mine.toString(), done.toString());
        assertThat(list.body().path("page").path("totalElements").asInt()).isEqualTo(2);
        assertThat(ids(read(as(me), "/api/v1/tasks?assigneeId=" + other))).isEmpty();

        assertThat(read(as(me), "/api/v1/tasks/" + mine).status()).isEqualTo(200);
        Answer foreign = read(as(me), "/api/v1/tasks/" + theirs);
        assertThat(foreign.status()).isEqualTo(404);
        assertThat(foreign.code()).isEqualTo("RESOURCE_NOT_FOUND");
    }

    @Test
    void uc025_ac2_aManagerSeesEveryTaskOfTheirWarehousesAndNoOther_andAdminSeesAll() throws Exception {
        UUID w1 = warehouse();
        UUID w2 = warehouse();
        UUID manager = manager(w1);
        UUID unassigned = task(w1, "UNASSIGNED", null);
        UUID assigned = task(w1, "ASSIGNED", worker(w1));
        UUID elsewhere = task(w2, "UNASSIGNED", null);

        assertThat(ids(read(as(manager), "/api/v1/tasks"))).containsExactlyInAnyOrder(unassigned.toString(),
                assigned.toString());
        // A1: the tasks without a worker
        assertThat(ids(read(as(manager), "/api/v1/tasks?status=UNASSIGNED"))).containsExactly(unassigned.toString());
        // A2: a warehouse outside the scope is an empty page
        Answer outside = read(as(manager), "/api/v1/tasks?warehouseId=" + w2);
        assertThat(outside.status()).isEqualTo(200);
        assertThat(ids(outside)).isEmpty();
        assertThat(read(as(manager), "/api/v1/tasks/" + elsewhere).status()).isEqualTo(404);
        assertThat(ids(read(admin(), "/api/v1/tasks"))).hasSize(3);
        assertThat(read(admin(), "/api/v1/tasks/" + elsewhere).status()).isEqualTo(200);
        assertThat(read(admin(), "/api/v1/tasks/" + UUID.randomUUID()).status()).isEqualTo(404);
    }

    @Test
    void uc025_ac3_filtersAreAndAcrossFieldsAndOrWithinAField() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        UUID receiving = task(warehouse, "ASSIGNED", worker);
        UUID picking = task(warehouse, "IN_PROGRESS", worker);
        jdbc.sql("UPDATE task SET type = 'PICKING', source_type = 'FULFILLMENT_ORDER' WHERE id = ?").param(picking)
                .update();
        UUID unassigned = task(warehouse, "UNASSIGNED", null);
        UUID source = jdbc.sql("SELECT source_id FROM task WHERE id = ?").param(picking).query(UUID.class).single();

        assertThat(ids(read(admin(), "/api/v1/tasks?status=ASSIGNED&status=IN_PROGRESS")))
                .containsExactlyInAnyOrder(receiving.toString(), picking.toString());
        assertThat(ids(read(admin(), "/api/v1/tasks?status=ASSIGNED&status=IN_PROGRESS&type=PICKING")))
                .containsExactly(picking.toString());
        assertThat(ids(read(admin(), "/api/v1/tasks?type=RECEIVING&type=PICKING&assigneeId=" + worker))).hasSize(2);
        assertThat(ids(read(admin(), "/api/v1/tasks?type=RECEIVING&warehouseId=" + warehouse)))
                .containsExactlyInAnyOrder(receiving.toString(), unassigned.toString());
        assertThat(ids(read(admin(), "/api/v1/tasks?sourceType=FULFILLMENT_ORDER&sourceId=" + source)))
                .containsExactly(picking.toString());
        assertThat(ids(read(admin(), "/api/v1/tasks?sourceId=" + source))).containsExactly(picking.toString());
        assertThat(ids(read(admin(), "/api/v1/tasks?sourceType=INBOUND_SHIPMENT&sourceId=" + source))).isEmpty();
        assertThat(ids(read(admin(), "/api/v1/tasks?status="))).hasSize(3);
    }

    @Test
    void uc025_sortingAndPaging() throws Exception {
        UUID warehouse = warehouse();
        UUID first = task(warehouse, "UNASSIGNED", null);
        UUID second = task(warehouse, "ASSIGNED", worker(warehouse));
        UUID third = task(warehouse, "UNASSIGNED", null);
        createdAt(first, "2026-01-01T00:00:00Z");
        createdAt(second, "2026-01-02T00:00:00Z");
        createdAt(third, "2026-01-03T00:00:00Z");

        assertThat(ids(read(admin(), "/api/v1/tasks"))).containsExactly(third.toString(), second.toString(),
                first.toString());
        assertThat(ids(read(admin(), "/api/v1/tasks?sort=createdAt,asc"))).containsExactly(first.toString(),
                second.toString(), third.toString());
        assertThat(ids(read(admin(), "/api/v1/tasks?sort=assignedAt,desc")).getFirst()).isEqualTo(second.toString());
        assertThat(read(admin(), "/api/v1/tasks?sort=type,asc&sort=createdAt,desc").status()).isEqualTo(200);
        Answer page = read(admin(), "/api/v1/tasks?page=1&size=2");
        assertThat(ids(page)).containsExactly(first.toString());
        assertThat(page.body().path("page").path("totalElements").asInt()).isEqualTo(3);
    }

    @Test
    void uc025_step4_aCardHasTheAssigneeAndAShortSourceSummary() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", worker);
        context(task);

        JsonNode card = read(as(worker), "/api/v1/tasks").body().path("content").get(0);

        assertThat(card.path("assignee").path("staffMemberId").asString()).isEqualTo(worker.toString());
        assertThat(card.path("assignee").path("displayName").asString()).isEqualTo("F L");
        assertThat(card.path("sourceNumber").asString()).isEqualTo("IN-1");
        assertThat(card.path("source").path("status").asString()).isEqualTo("SUBMITTED");
        assertThat(card.path("source").path("lineCount").asInt()).isEqualTo(2);
        assertThat(card.path("source").path("totalQuantity").asInt()).isEqualTo(7);
        assertThat(card.has("startedAt")).isFalse();
    }

    @Test
    void uc025_ac4_detailHasTheSourceContextAndTheOrderedHistory_withoutBuyerData() throws Exception {
        UUID warehouse = warehouse();
        UUID first = worker(warehouse);
        UUID second = worker(warehouse);
        UUID manager = manager(warehouse);
        UUID task = task(warehouse, "ASSIGNED", second);
        context(task);
        jdbc.sql("""
                        INSERT INTO task_assignment (id, task_id, from_staff_member_id, to_staff_member_id, reason,
                            changed_by_user_id, changed_at)
                        VALUES (:id1, :task, :first, :second, 'MANUAL', :by, '2026-02-02T00:00:00Z'),
                            (:id2, :task, NULL, :first, 'TASK_CREATED', NULL, '2026-02-01T00:00:00Z')""")
                .param("id1", Ids.newId()).param("id2", Ids.newId()).param("task", task).param("first", first)
                .param("second", second).param("by", userOf(manager)).update();

        Answer detail = read(as(manager), "/api/v1/tasks/" + task);

        assertThat(detail.status()).isEqualTo(200);
        JsonNode source = detail.body().path("source");
        assertThat(source.path("attributes").path("expectedArrivalDate").asString()).isEqualTo("2026-05-01");
        assertThat(source.path("attributes").path("packageCount").asInt()).isEqualTo(2);
        assertThat(source.path("lines")).hasSize(2);
        assertThat(detail.body().toString()).doesNotContain("secret");
        JsonNode history = detail.body().path("assignmentHistory");
        assertThat(history.get(0).path("reason").asString()).isEqualTo("TASK_CREATED");
        assertThat(history.get(0).has("from")).isFalse();
        assertThat(history.get(0).has("changedByUserId")).isFalse();
        assertThat(history.get(1).path("from").path("staffMemberId").asString()).isEqualTo(first.toString());
        assertThat(history.get(1).path("to").path("staffMemberId").asString()).isEqualTo(second.toString());
        assertThat(history.get(1).path("changedByUserId").asString()).isEqualTo(userOf(manager).toString());
    }

    @Test
    void uc025_a4_anInactiveMemberHasNoScope() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = staff("WAREHOUSE_WORKER", "INACTIVE", warehouse);
        UUID manager = staff("WAREHOUSE_MANAGER", "INACTIVE", warehouse);
        UUID task = task(warehouse, "ASSIGNED", worker);

        for (UUID caller : List.of(worker, manager)) {
            assertThat(ids(read(as(caller), "/api/v1/tasks"))).isEmpty();
            assertThat(read(as(caller), "/api/v1/tasks/" + task).status()).isEqualTo(404);
        }
    }

    @Test
    void uc025_br1_aWorkerWhoLeftTheWarehouseSeesItsTasksNoMore() throws Exception {
        UUID old = warehouse();
        UUID current = warehouse();
        UUID worker = worker(current);
        UUID task = task(old, "COMPLETED", worker);

        assertThat(ids(read(as(worker), "/api/v1/tasks"))).isEmpty();
        assertThat(read(as(worker), "/api/v1/tasks/" + task).status()).isEqualTo(404);
    }

    @Test
    void uc025_ac5ac6_errors() throws Exception {
        for (String query : List.of("status=DONE", "type=X", "sourceType=X", "warehouseId=1", "assigneeId=1",
                "sourceId=1", "page=-1", "size=101", "sort=status,asc", "sort=createdAt,up")) {
            Answer answer = read(admin(), "/api/v1/tasks?" + query);
            assertThat(answer.status()).as(query).isEqualTo(400);
            assertThat(answer.code()).as(query).isEqualTo("VALIDATION_FAILED");
        }
        assertThat(read(admin(), "/api/v1/tasks/abc").status()).isEqualTo(400);
        assertThat(read(null, "/api/v1/tasks").status()).isEqualTo(401);
        assertThat(read(TestTokens.bearer(Roles.SELLER), "/api/v1/tasks").status()).isEqualTo(403);
        assertThat(read(TestTokens.bearer(Roles.SELLER), "/api/v1/tasks/" + UUID.randomUUID()).status())
                .isEqualTo(403);
    }

    @Test
    void theListsUseTheIndexesOfTheDataModelWithManyTasks() {
        UUID warehouse = warehouse();
        UUID other = warehouse();
        UUID worker = worker(warehouse);
        UUID colleague = worker(warehouse);
        for (UUID[] block : new UUID[][] {{warehouse, worker}, {other, colleague}, {other, colleague}}) {
            jdbc.sql("""
                            INSERT INTO task (id, type, warehouse_id, seller_id, source_type, source_id, source_number,
                                status, assignee_staff_member_id, assigned_at, completed_at, created_from_event_id,
                                created_at)
                            SELECT gen_random_uuid(), 'RECEIVING', :warehouse, gen_random_uuid(), 'INBOUND_SHIPMENT',
                                gen_random_uuid(), 'IN-' || n,
                                CASE WHEN n % 100 = 0 THEN 'ASSIGNED' ELSE 'COMPLETED' END,
                                CASE WHEN n % 20 = 0 THEN CAST(:assignee AS uuid) END,
                                CASE WHEN n % 100 = 0 THEN now() END,
                                CASE WHEN n % 100 = 0 THEN NULL ELSE now() END, gen_random_uuid(),
                                now() - n * interval '1 minute'
                            FROM generate_series(1, 8000) n""")
                    .param("warehouse", block[0]).param("assignee", block[1].toString()).update();
        }
        executeAsOwner("ANALYZE task");
        UUID source = jdbc.sql("SELECT source_id FROM task LIMIT 1").query(UUID.class).single();

        assertThat(plan(new TaskSearchRepository.Filter(null, null, null, List.of(warehouse), worker, null, null)))
                .contains("ix_task_assignee_status").doesNotContain("Seq Scan on task t");
        assertThat(plan(new TaskSearchRepository.Filter(List.of(TaskStatus.ASSIGNED), null, null,
                List.of(warehouse), null, null, null)))
                .contains("ix_task_warehouse_").doesNotContain("Seq Scan on task t");
        assertThat(plan(new TaskSearchRepository.Filter(null, null, null, null, null, null, source)))
                .contains("uq_task_source_type").doesNotContain("Seq Scan on task t");
    }

    private String plan(TaskSearchRepository.Filter filter) {
        var query = TaskSearchRepository.query(filter);
        return String.join("\n", jdbc.sql("EXPLAIN " + TaskSearchRepository.pageSql(query,
                        Sort.by("createdAt").descending().and(Sort.by("id"))))
                .params(query.params()).param("limit", 20).param("offset", 0).query(String.class).list());
    }
}
