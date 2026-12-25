package com.wfp.warehouse.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

import com.wfp.warehouse.common.security.Roles;
import com.wfp.warehouse.support.TestTokens;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** UC-WAREHOUSE-018 (record), 019 (list) and 020 (remove); the names and comments cite the criteria. */
class StaffAbsenceIntegrationTest extends TaskApiTestBase {

    /** 25 hours apart: today in the east is always a later date than today in the west. */
    private static final String EAST = "Pacific/Kiritimati";
    private static final String WEST = "Pacific/Pago_Pago";

    @Autowired TaskLifecycleService lifecycle;
    @Autowired com.wfp.warehouse.warehouse.WarehouseService warehouses;
    @Autowired TransactionTemplate tx;

    /** The staff API only knows members with a sync job, as every real one has. */
    @Override
    protected UUID staff(String role, String status, UUID... memberOf) {
        UUID id = super.staff(role, status, memberOf);
        jdbc.sql("INSERT INTO keycloak_sync_job (staff_member_id) VALUES (?)").param(id).update();
        return id;
    }

    private static LocalDate today(String zone) {
        return LocalDate.now(ZoneId.of(zone));
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    private static String url(UUID member) {
        return "/api/v1/staff-members/" + member + "/absences";
    }

    private static String body(LocalDate from, LocalDate to, String note) {
        return "{\"fromDate\":\"" + from + "\",\"toDate\":\"" + to + "\""
                + (note == null ? "" : ",\"note\":\"" + note + "\"") + "}";
    }

    private Answer record(String token, UUID member, LocalDate from, LocalDate to) throws Exception {
        return send(token, url(member), body(from, to, null), null);
    }

    private Answer remove(String token, UUID member, Object absenceId) throws Exception {
        var request = delete(url(member) + "/" + absenceId);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        var response = mvc.perform(request).andReturn().getResponse();
        String content = response.getContentAsString();
        return new Answer(response.getStatus(), content.isEmpty() ? json.createObjectNode() : json.readTree(content));
    }

    private List<JsonNode> auditDataOf(UUID member) {
        return auditsOf(member).stream().map(event -> event.path("data")).toList();
    }

    private List<String> reasonsOf(UUID task) {
        return jdbc.sql("SELECT reason FROM task_assignment WHERE task_id = ? ORDER BY changed_at, id").param(task)
                .query(String.class).list();
    }

    private long absencesOf(UUID member) {
        return jdbc.sql("SELECT count(*) FROM staff_absence WHERE staff_member_id = ?").param(member)
                .query(Long.class).single();
    }

    // UC-018 AC1 and AC2: 201 and audit; today's absence moves the ASSIGNED tasks, IN_PROGRESS ones stay
    @Test
    void recordCoveringToday_isAuditedAndMovesTheNotStartedTasks() throws Exception {
        UUID warehouse = warehouse();
        UUID manager = manager(warehouse);
        UUID absent = worker(warehouse);
        UUID other = worker(warehouse);
        UUID open = task(warehouse, "ASSIGNED", absent);
        UUID started = task(warehouse, "IN_PROGRESS", absent);

        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url(absent))
                .header(HttpHeaders.AUTHORIZATION, as(manager)).contentType("application/json")
                .content(body(today(), today().plusDays(2), "  very private  "));
        var response = mvc.perform(request).andReturn().getResponse();
        JsonNode created = json.readTree(response.getContentAsString());

        assertThat(response.getStatus()).isEqualTo(201);
        assertThat(response.getHeader("Location"))
                .isEqualTo(url(absent) + "/" + created.path("id").asString());
        assertThat(created.path("staffMemberId").asString()).isEqualTo(absent.toString());
        assertThat(created.path("fromDate").asString()).isEqualTo(today().toString());
        assertThat(created.path("toDate").asString()).isEqualTo(today().plusDays(2).toString());
        assertThat(created.path("note").asString()).isEqualTo("very private");
        assertThat(created.path("createdAt").asString()).endsWith("Z");

        assertThat(assigneeOf(open)).isEqualTo(other);
        assertThat(assigneeOf(started)).isEqualTo(absent);
        assertThat(reasonsOf(open)).containsExactly("ABSENCE");
        assertThat(typesOf(open)).containsExactly("TaskAssigned");
        assertThat(eventsOf(open).getFirst().path("data").path("reason").asString()).isEqualTo("ABSENCE");
        assertThat(typesOf(started)).isEmpty();

        JsonNode audit = auditDataOf(absent).getFirst();
        assertThat(audit.path("action").asString()).isEqualTo("STAFF_ABSENCE_RECORDED");
        assertThat(audit.path("resourceType").asString()).isEqualTo("STAFF_MEMBER");
        assertThat(audit.path("warehouseId").asString()).isEqualTo(warehouse.toString());
        assertThat(audit.path("details").propertyNames()).containsExactlyInAnyOrder("fromDate", "toDate");
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE payload::text LIKE '%very private%'")
                .query(Long.class).single()).isZero();
    }

    // UC-018 step 4, UC-020 AC1 and AC2: without a candidate the task waits and the removal assigns it
    @Test
    void removingTodaysAbsence_assignsTheWaitingTask() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", worker);

        String id = record(admin(), worker, today(), today()).body().path("id").asString();
        assertThat(statusOf(task)).isEqualTo("UNASSIGNED");
        assertThat(typesOf(task)).containsExactly("TaskUnassigned");

        assertThat(remove(admin(), worker, id).status()).isEqualTo(204);

        assertThat(assigneeOf(task)).isEqualTo(worker);
        assertThat(reasonsOf(task)).containsExactly("ABSENCE", "WORKER_AVAILABLE");
        assertThat(typesOf(task)).containsExactly("TaskUnassigned", "TaskAssigned");
        assertThat(absencesOf(worker)).isZero();
        assertThat(auditDataOf(worker)).extracting(a -> a.path("action").asString())
                .containsExactlyInAnyOrder("STAFF_ABSENCE_RECORDED", "STAFF_ABSENCE_REMOVED");
        assertThat(auditDataOf(worker)).allSatisfy(a -> assertThat(a.path("details").path("fromDate").asString())
                .isEqualTo(today().toString()));
        assertThat(remove(admin(), worker, id).status()).isEqualTo(404);
    }

    // UC-018 AC5, A1, A2, A3; UC-020 AC1: a future or past absence moves nothing
    @Test
    void futureAndPastAbsences_moveNothing() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", worker);
        UUID manager = manager(warehouse);

        Answer future = record(admin(), worker, today().plusDays(2), today().plusDays(3));
        assertThat(future.status()).isEqualTo(201);
        assertThat(record(admin(), worker, today().minusDays(400), today().minusDays(40)).status()).isEqualTo(201);
        assertThat(record(admin(), manager, today(), today()).status()).isEqualTo(201);
        assertThat(assigneeOf(task)).isEqualTo(worker);
        assertThat(typesOf(task)).isEmpty();

        assertThat(remove(admin(), worker, future.body().path("id").asString()).status()).isEqualTo(204);
        assertThat(absencesOf(worker)).isEqualTo(1);
    }

    // UC-018 BR-1 and step 4: "today" is that of each task's warehouse
    @Test
    void today_isEvaluatedPerWarehouse_forAMemberOfTwo() throws Exception {
        UUID east = warehouse(EAST, true);
        UUID west = warehouse(WEST, true);
        UUID both = worker(east, west);
        UUID inEast = worker(east);
        worker(west);
        UUID eastTask = task(east, "ASSIGNED", both);
        UUID westTask = task(west, "ASSIGNED", both);

        assertThat(record(admin(), both, today(EAST), today(EAST)).status()).isEqualTo(201);

        assertThat(assigneeOf(eastTask)).isEqualTo(inEast);
        assertThat(assigneeOf(westTask)).isEqualTo(both);
        // two warehouses: the audit entry belongs to neither (TL-28)
        assertThat(auditDataOf(both).getFirst().has("warehouseId")).isFalse();
    }

    // UC-020 AC3, TL-17 and TL-24: past only if past in every warehouse of the member
    @Test
    void pastAbsence_isRemovableOnlyWhileItIsCurrentSomewhere() throws Exception {
        UUID east = warehouse(EAST, true);
        UUID west = warehouse(WEST, false);
        UUID both = worker(east, west);
        UUID eastOnly = worker(east);
        LocalDate westToday = today(WEST);

        String current = record(admin(), both, westToday, westToday).body().path("id").asString();
        String past = record(admin(), eastOnly, westToday, westToday).body().path("id").asString();
        String older = record(admin(), both, westToday.minusDays(5), westToday.minusDays(1)).body().path("id")
                .asString();

        assertThat(remove(admin(), both, current).status()).isEqualTo(204);
        for (Answer answer : List.of(remove(admin(), eastOnly, past), remove(admin(), both, older))) {
            assertThat(answer.status()).isEqualTo(422);
            assertThat(answer.code()).isEqualTo("VALIDATION_FAILED");
        }
        assertThat(absencesOf(eastOnly)).isEqualTo(1);
        assertThat(absencesOf(both)).isEqualTo(1);
    }

    // shortening an absence is removing it and recording it again
    @Test
    void shorteningByRemoveAndRecord_endsWithTheRightAssignee() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        UUID task = task(warehouse, "ASSIGNED", worker);
        String id = record(admin(), worker, today(), today().plusDays(5)).body().path("id").asString();

        assertThat(remove(admin(), worker, id).status()).isEqualTo(204);
        assertThat(record(admin(), worker, today(), today().plusDays(1)).status()).isEqualTo(201);

        assertThat(statusOf(task)).isEqualTo("UNASSIGNED");
        assertThat(reasonsOf(task)).containsExactly("ABSENCE", "WORKER_AVAILABLE", "ABSENCE");
    }

    // UC-018 AC3: overlap is 409, adjacent ranges are allowed
    @Test
    void overlappingAbsences_areRejected() throws Exception {
        UUID warehouse = warehouse();
        UUID worker = worker(warehouse);
        LocalDate day = today().plusDays(10);
        assertThat(record(admin(), worker, day, day.plusDays(4)).status()).isEqualTo(201);

        for (LocalDate[] range : new LocalDate[][] {{day, day.plusDays(4)}, {day.minusDays(2), day},
                {day.plusDays(4), day.plusDays(9)}, {day.plusDays(1), day.plusDays(2)},
                {day.minusDays(1), day.plusDays(5)}}) {
            Answer answer = record(admin(), worker, range[0], range[1]);
            assertThat(answer.status()).isEqualTo(409);
            assertThat(answer.code()).isEqualTo("ABSENCE_OVERLAPS");
        }
        assertThat(record(admin(), worker, day.minusDays(3), day.minusDays(1)).status()).isEqualTo(201);
        assertThat(record(admin(), worker, day.plusDays(5), day.plusDays(5)).status()).isEqualTo(201);
        assertThat(record(admin(), worker(warehouse), day, day).status()).isEqualTo(201);
        assertThat(absencesOf(worker)).isEqualTo(3);
    }

    // UC-018 AC3 as two requests at the same time
    @Test
    void overlappingAbsencesSentAtOnce_oneWins() throws Exception {
        UUID worker = worker(warehouse());
        Callable<String> request = () -> {
            Answer answer = record(admin(), worker, today(), today());
            return answer.status() + " " + answer.body().path("code").asString("");
        };

        assertThat(overlap(lockStaff(worker), List.of(request, request)))
                .containsExactly("201 ", "409 ABSENCE_OVERLAPS");
        assertThat(absencesOf(worker)).isEqualTo(1);
        assertThat(auditsOf(worker)).hasSize(1);
    }

    // the engine chose the member first: the absence waits for it and then moves the new task
    @Test
    void absenceRecordedWhileTheEngineAssigns_movesTheNewTask() throws Exception {
        UUID warehouse = warehouse();
        UUID first = worker(warehouse);
        UUID second = worker(warehouse);
        assignedAt(second, warehouse, "2026-01-01T00:00:00Z");
        UUID source = UUID.randomUUID();

        assertThat(overlap(openTransaction("LOCK TABLE task IN SHARE MODE"),
                List.of(create(warehouse, source), () -> "" + record(admin(), first, today(), today()).status())))
                .containsExactly("done", "201");

        UUID task = taskOf(source);
        assertThat(assigneeOf(task)).isEqualTo(second);
        assertThat(reasonsOf(task)).containsExactly("TASK_CREATED", "ABSENCE");
    }

    // the absence is committed while the engine decides: the member is not chosen
    @Test
    void absenceCommittedBeforeTheEngineDecides_excludesTheMember() throws Exception {
        UUID warehouse = warehouse();
        UUID first = worker(warehouse);
        UUID second = worker(warehouse);
        assignedAt(second, warehouse, "2026-01-01T00:00:00Z");
        UUID source = UUID.randomUUID();

        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
             Connection blocker = holdDecisionLock()) {
            var created = executor.submit(create(warehouse, source));
            try {
                awaitBlockedTransactions(1);
                assertThat(record(admin(), first, today(), today()).status()).isEqualTo(201);
            } finally {
                blocker.commit();
            }
            created.get(30, java.util.concurrent.TimeUnit.SECONDS);
        }

        assertThat(assigneeOf(taskOf(source))).isEqualTo(second);
        assertThat(reasonsOf(taskOf(source))).containsExactly("TASK_CREATED");
    }

    // UC-018 BR-4: a start that comes first keeps the task; one that comes after the move gets 404
    @Test
    void absenceAgainstStart_bothOrders() throws Exception {
        UUID warehouse = warehouse();
        UUID first = worker(warehouse);
        UUID second = worker(warehouse);
        UUID third = worker(warehouse);

        UUID startedFirst = task(warehouse, "ASSIGNED", first);
        String firstToken = as(first);
        assertThat(overlap(lockTask(startedFirst), List.of(() -> "" + start(firstToken, startedFirst).status(),
                () -> "" + record(admin(), first, today(), today()).status()))).containsExactly("200", "201");
        assertThat(statusOf(startedFirst)).isEqualTo("IN_PROGRESS");
        assertThat(assigneeOf(startedFirst)).isEqualTo(first);

        UUID movedFirst = task(warehouse, "ASSIGNED", second);
        String secondToken = as(second);
        assertThat(overlap(lockTask(movedFirst), List.of(() -> "" + record(admin(), second, today(), today()).status(),
                () -> "" + start(secondToken, movedFirst).status()))).containsExactly("201", "404");
        assertThat(assigneeOf(movedFirst)).isEqualTo(third);
        assertThat(statusOf(movedFirst)).isEqualTo("ASSIGNED");
    }

    // UC-018 AC4 and E3
    @Test
    void invalidBodies() throws Exception {
        UUID worker = worker(warehouse());
        LocalDate day = today();
        List<String> invalid = List.of(body(day, day.minusDays(1), null), body(day, day.plusDays(367), null),
                "{\"toDate\":\"2026-01-01\"}", "{\"fromDate\":\"2026-01-01\"}", "{}",
                body(day, day, "x".repeat(1001)), body(day, day, "a\\u0000b"),
                "{\"fromDate\":\"+10000-01-01\",\"toDate\":\"+10000-01-02\"}");
        for (String body : invalid) {
            Answer answer = send(admin(), url(worker), body, null);
            assertThat(answer.status()).as(body).isEqualTo(422);
            assertThat(answer.code()).as(body).isEqualTo("VALIDATION_FAILED");
        }
        List<String> malformed = List.of("{", "{\"fromDate\":\"tomorrow\",\"toDate\":\"2026-01-01\"}",
                "{\"fromDate\":\"2026-02-30\",\"toDate\":\"2026-03-01\"}",
                "{\"fromDate\":20000,\"toDate\":\"2026-03-01\"}",
                "{\"fromDate\":[2026,3,1],\"toDate\":\"2026-03-01\"}",
                "{\"fromDate\":\"2026-03-01T10:00:00Z\",\"toDate\":\"2026-03-01\"}");
        for (String body : malformed) {
            Answer answer = send(admin(), url(worker), body, null);
            assertThat(answer.status()).as(body).isEqualTo(400);
            assertThat(answer.code()).as(body).isEqualTo("MALFORMED_REQUEST");
        }
        assertThat(absencesOf(worker)).isZero();
        assertThat(record(admin(), worker, day, day.plusDays(366)).status()).isEqualTo(201);
    }

    // UC-018 AC6 to AC8, UC-020 E1 and E3: roles and warehouse scope
    @Test
    void writes_followRolesAndWarehouseScope() throws Exception {
        UUID mine = warehouse();
        UUID theirs = warehouse();
        UUID worker = worker(mine, theirs);
        UUID stranger = worker(theirs);
        UUID manager = manager(mine);
        UUID inactive = staff("WAREHOUSE_WORKER", "INACTIVE", mine);
        LocalDate day = today().plusDays(3);

        Answer byManager = record(as(manager), worker, day, day);
        assertThat(byManager.status()).isEqualTo(201);
        String id = byManager.body().path("id").asString();
        String foreign = record(admin(), stranger, day, day).body().path("id").asString();

        assertThat(record(as(manager), stranger, day, day).status()).isEqualTo(404);
        assertThat(remove(as(manager), stranger, foreign).status()).isEqualTo(404);
        assertThat(record(admin(), UUID.randomUUID(), day, day).status()).isEqualTo(404);
        assertThat(remove(admin(), UUID.randomUUID(), id).status()).isEqualTo(404);
        assertThat(remove(admin(), worker, foreign).status()).isEqualTo(404);
        assertThat(remove(admin(), worker, "x").status()).isEqualTo(400);

        String seller = TestTokens.bearer(Roles.SELLER);
        for (String token : List.of(as(worker), seller)) {
            assertThat(record(token, worker, day.plusDays(1), day.plusDays(1)).status()).isEqualTo(403);
            assertThat(remove(token, worker, id).status()).isEqualTo(403);
        }
        assertThat(record(null, worker, day, day).status()).isEqualTo(401);
        assertThat(remove(null, worker, id).status()).isEqualTo(401);

        UUID former = staff("WAREHOUSE_MANAGER", "INACTIVE", mine);
        assertThat(record(as(former), worker, day.plusDays(1), day.plusDays(1)).status()).isEqualTo(403);
        assertThat(remove(as(former), worker, id).status()).isEqualTo(403);

        // an inactive member can still have a record
        assertThat(record(as(manager), inactive, day, day).status()).isEqualTo(201);
        assertThat(remove(as(manager), worker, id).status()).isEqualTo(204);
    }

    // UC-019 AC1, AC2, AC4 and AC5
    @Test
    void list_followsRolesAndWarehouseScope() throws Exception {
        UUID mine = warehouse();
        UUID theirs = warehouse();
        UUID worker = worker(mine);
        UUID colleague = worker(mine);
        UUID manager = manager(mine);
        UUID otherManager = manager(theirs);
        send(admin(), url(worker), body(today(), today(), "own note"), null);

        for (String token : List.of(as(worker), as(manager), admin())) {
            Answer answer = read(token, url(worker));
            assertThat(answer.status()).isEqualTo(200);
            assertThat(answer.body().path("content").get(0).path("note").asString()).isEqualTo("own note");
        }
        assertThat(read(as(manager), url(manager)).status()).isEqualTo(200);
        assertThat(read(as(worker), url(colleague)).status()).isEqualTo(404);
        assertThat(read(as(worker), url(manager)).status()).isEqualTo(404);
        assertThat(read(as(otherManager), url(worker)).status()).isEqualTo(404);
        assertThat(read(admin(), url(UUID.randomUUID())).status()).isEqualTo(404);
        assertThat(read(TestTokens.bearer(Roles.SELLER), url(worker)).status()).isEqualTo(403);
        assertThat(read(null, url(worker)).status()).isEqualTo(401);

        UUID former = staff("WAREHOUSE_WORKER", "INACTIVE", mine);
        assertThat(read(as(former), url(former)).status()).isEqualTo(404);
    }

    // UC-019 AC3 and AC4: from and to mean overlap, default sort fromDate (TL-13)
    @Test
    void list_filtersByOverlapAndSorts() throws Exception {
        UUID worker = worker(warehouse());
        LocalDate day = LocalDate.of(2030, 6, 10);
        record(admin(), worker, day.plusDays(20), day.plusDays(22));
        record(admin(), worker, day, day.plusDays(2));
        record(admin(), worker, day.plusDays(10), day.plusDays(12));

        assertThat(starts(worker, "")).containsExactly("2030-06-10", "2030-06-20", "2030-06-30");
        assertThat(starts(worker, "?sort=fromDate,desc")).containsExactly("2030-06-30", "2030-06-20", "2030-06-10");
        assertThat(starts(worker, "?sort=createdAt")).containsExactly("2030-06-30", "2030-06-10", "2030-06-20");
        assertThat(starts(worker, "?from=2030-06-12&to=2030-06-20")).containsExactly("2030-06-10", "2030-06-20");
        assertThat(starts(worker, "?from=2030-06-13")).containsExactly("2030-06-20", "2030-06-30");
        assertThat(starts(worker, "?to=2030-06-19")).containsExactly("2030-06-10");
        assertThat(starts(worker, "?from=2030-06-21&to=2030-06-21")).containsExactly("2030-06-20");
        JsonNode page = read(admin(), url(worker) + "?size=2&page=1").body();
        assertThat(page.path("content")).hasSize(1);
        assertThat(page.path("page").path("totalElements").asInt()).isEqualTo(3);

        for (String query : List.of("?from=x", "?to=2030-13-01", "?from=2030-06-02&to=2030-06-01",
                "?from=%2B10000-01-01", "?sort=note", "?sort=fromDate,up", "?page=-1", "?size=101")) {
            Answer answer = read(admin(), url(worker) + query);
            assertThat(answer.status()).as(query).isEqualTo(400);
            assertThat(answer.code()).as(query).isEqualTo("VALIDATION_FAILED");
        }
    }

    @Test
    void sameIdempotencyKey_recordsOnce() throws Exception {
        UUID worker = worker(warehouse());
        String key = UUID.randomUUID().toString();
        String body = body(today(), today(), null);

        Answer first = send(admin(), url(worker), body, key);
        Answer replay = send(admin(), url(worker), body, key);
        assertThat(first.status()).isEqualTo(201);
        assertThat(replay.status()).isEqualTo(201);
        assertThat(replay.body()).isEqualTo(first.body());
        assertThat(absencesOf(worker)).isEqualTo(1);
        assertThat(auditsOf(worker)).hasSize(1);
    }

    private List<String> starts(UUID member, String query) throws Exception {
        return read(admin(), url(member) + query).body().path("content").valueStream()
                .map(a -> a.path("fromDate").asString()).toList();
    }

    private Connection lockTask(UUID task) throws Exception {
        return openTransaction("SELECT id FROM task WHERE id = '" + task + "' FOR UPDATE");
    }

    private Connection lockStaff(UUID member) throws Exception {
        return openTransaction("SELECT id FROM staff_member WHERE id = '" + member + "' FOR UPDATE");
    }

    /** What an event listener does when a shipment needs a receiving task. */
    private Callable<String> create(UUID warehouse, UUID source) {
        return () -> {
            tx.executeWithoutResult(s -> {
                warehouses.lockForTasks(warehouse);
                lifecycle.create(TaskType.RECEIVING,
                        new SourceRef(SourceType.INBOUND_SHIPMENT, source, "IN-9", UUID.randomUUID(), warehouse),
                        UUID.randomUUID());
            });
            return "done";
        };
    }

    private UUID taskOf(UUID source) {
        return jdbc.sql("SELECT id FROM task WHERE source_id = ?").param(source).query(UUID.class).single();
    }
}
