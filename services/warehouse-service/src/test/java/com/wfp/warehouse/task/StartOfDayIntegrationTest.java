package com.wfp.warehouse.task;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.warehouse.common.retention.RetentionJob;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.convention.TestBean;

/** UC-WAREHOUSE-028 with a clock the test sets; ticks are the calls a schedule would make. */
class StartOfDayIntegrationTest extends TaskTestBase {

    private static final MutableClock CLOCK = new MutableClock();

    @TestBean Clock clock;

    static Clock clock() {
        return CLOCK;
    }

    @Autowired StartOfDayJob job;
    @Autowired StartOfDayRunRepository runs;
    @Autowired RetentionJob retention;

    @AfterEach
    void realTime() {
        CLOCK.now = null;
        executeAsOwner("DROP TRIGGER IF EXISTS test_fail ON task_assignment; DROP FUNCTION IF EXISTS test_fail()");
    }

    private void at(String instant) {
        CLOCK.now = Instant.parse(instant);
    }

    private UUID warehouse(String zone, String dayStart) {
        UUID id = warehouse(zone, true);
        dayStart(id, dayStart);
        return id;
    }

    private void dayStart(UUID warehouse, String time) {
        jdbc.sql("UPDATE warehouse SET day_start_time = CAST(? AS time) WHERE id = ?").params(time, warehouse)
                .update();
    }

    private void absentOn(UUID member, String day) {
        absent(member, LocalDate.parse(day), LocalDate.parse(day));
    }

    private List<Map<String, Object>> runsOf(UUID warehouse) {
        return jdbc.sql("SELECT business_date::text AS date, status, attempts, reassigned_count, assigned_count, "
                        + "unassigned_count, last_error FROM start_of_day_run WHERE warehouse_id = ? "
                        + "ORDER BY business_date").param(warehouse).query().listOfRows();
    }

    private Map<String, Object> runOf(UUID warehouse) {
        assertThat(runsOf(warehouse)).hasSize(1);
        return runsOf(warehouse).getFirst();
    }

    private List<String> reasonsOf(UUID task) {
        return jdbc.sql("SELECT reason FROM task_assignment WHERE task_id = ? ORDER BY changed_at, id").param(task)
                .query(String.class).list();
    }

    // UC-028 AC1: 06:00 local time of Europe/Istanbul is 03:00 UTC, once for the warehouse and date
    @Test
    void uc028_ac1_runsOnceFromTheLocalStartTime() {
        UUID warehouse = warehouse("Europe/Istanbul", "06:00");

        at("2030-03-10T02:59:59Z");
        job.tick();
        assertThat(runsOf(warehouse)).isEmpty();

        at("2030-03-10T03:00:00Z");
        job.tick();
        job.tick();
        at("2030-03-10T20:59:00Z");
        job.tick();
        assertThat(runOf(warehouse)).containsEntry("date", "2030-03-10").containsEntry("status", "COMPLETED")
                .containsEntry("attempts", 1);

        at("2030-03-11T03:00:00Z");
        job.tick();
        assertThat(runsOf(warehouse)).hasSize(2);
    }

    // UC-028 AC2, AC3, BR-2, BR-3: absent workers lose their ASSIGNED tasks, the unassigned ones are retried
    @Test
    void uc028_ac2_ac3_movesTheTasksOfAbsentWorkersAndRetriesTheUnassigned() {
        UUID warehouse = warehouse("UTC", "06:00");
        UUID absent = worker(warehouse);
        UUID present = worker(warehouse);
        absentOn(absent, "2030-03-10");
        UUID open = task(warehouse, "ASSIGNED", absent);
        UUID started = task(warehouse, "IN_PROGRESS", absent);
        UUID waiting = task(warehouse, "UNASSIGNED", null);
        UUID others = task(warehouse, "ASSIGNED", present);

        at("2030-03-10T06:00:00Z");
        job.tick();

        assertThat(assigneeOf(open)).isEqualTo(present);
        assertThat(assigneeOf(waiting)).isEqualTo(present);
        assertThat(assigneeOf(started)).isEqualTo(absent);
        assertThat(typesOf(started)).isEmpty();
        assertThat(typesOf(others)).isEmpty();
        for (UUID task : List.of(open, waiting)) {
            assertThat(reasonsOf(task)).containsExactly("START_OF_DAY");
            assertThat(typesOf(task)).containsExactly("TaskAssigned");
            assertThat(eventsOf(task).getFirst().path("data").path("assignedByUserId").asString())
                    .isEqualTo("system:warehouse-service");
        }
        assertThat(runOf(warehouse)).containsEntry("reassigned_count", 1).containsEntry("assigned_count", 1)
                .containsEntry("unassigned_count", 0);
    }

    // UC-028 AC2: without a candidate the task becomes UNASSIGNED, counted once and published once
    @Test
    void uc028_ac2_withoutACandidate_theTaskIsUnassigned() {
        UUID warehouse = warehouse("UTC", "06:00");
        UUID absent = worker(warehouse);
        absentOn(absent, "2030-03-10");
        UUID open = task(warehouse, "ASSIGNED", absent);

        at("2030-03-10T06:00:00Z");
        job.tick();

        assertThat(statusOf(open)).isEqualTo("UNASSIGNED");
        assertThat(typesOf(open)).containsExactly("TaskUnassigned");
        assertThat(runOf(warehouse)).containsEntry("reassigned_count", 0).containsEntry("assigned_count", 0)
                .containsEntry("unassigned_count", 1);
    }

    // UC-028 step 1: a deactivation whose reassignment was interrupted is repeated by the job
    @Test
    void uc028_step1_movesTheTasksOfAnInactiveAssignee() {
        UUID warehouse = warehouse("UTC", "06:00");
        UUID gone = staff("WAREHOUSE_WORKER", "INACTIVE", warehouse);
        UUID present = worker(warehouse);
        UUID open = task(warehouse, "ASSIGNED", gone);
        UUID started = task(warehouse, "IN_PROGRESS", gone);

        at("2030-03-10T06:00:00Z");
        job.tick();

        assertThat(assigneeOf(open)).isEqualTo(present);
        assertThat(reasonsOf(open)).containsExactly("START_OF_DAY");
        assertThat(typesOf(open)).containsExactly("TaskAssigned");
        assertThat(assigneeOf(started)).isEqualTo(gone);
        assertThat(typesOf(started)).isEmpty();
        assertThat(runOf(warehouse)).containsEntry("reassigned_count", 1);
    }

    // UC-028 step 1: the same for a removed membership; the member keeps the tasks of their other warehouses
    @Test
    void uc028_step1_movesTheTasksOfAFormerMember() {
        UUID warehouse = warehouse("UTC", "06:00");
        UUID other = warehouse("UTC", "06:00");
        UUID former = worker(other);
        UUID open = task(warehouse, "ASSIGNED", former);
        UUID started = task(warehouse, "IN_PROGRESS", former);
        UUID elsewhere = task(other, "ASSIGNED", former);

        at("2030-03-10T06:00:00Z");
        job.tick();

        assertThat(statusOf(open)).isEqualTo("UNASSIGNED");
        assertThat(reasonsOf(open)).containsExactly("START_OF_DAY");
        assertThat(typesOf(open)).containsExactly("TaskUnassigned");
        assertThat(assigneeOf(started)).isEqualTo(former);
        assertThat(assigneeOf(elsewhere)).isEqualTo(former);
        assertThat(runOf(warehouse)).containsEntry("unassigned_count", 1);
    }

    // the reasons are asked again under the locks: reactivated or added again after the listing, the task stays
    @Test
    void uc028_step1_aReasonGoneWhenTheLockIsHeld_movesNothing() throws Exception {
        UUID warehouse = warehouse("UTC", "06:00");
        UUID back = staff("WAREHOUSE_WORKER", "INACTIVE", warehouse);
        UUID addedAgain = worker();
        worker(warehouse);
        UUID one = task(warehouse, "ASSIGNED", back);
        UUID two = task(warehouse, "ASSIGNED", addedAgain);
        at("2030-03-10T06:00:00Z");

        try (var executor = Executors.newVirtualThreadPerTaskExecutor(); Connection blocker = holdDecisionLock()) {
            var run = executor.submit(job::tick);
            try {
                awaitBlockedTransactions(1); // both tasks are listed, the first one waits for the decision lock
                jdbc.sql("UPDATE staff_member SET status = 'ACTIVE' WHERE id = ?").param(back).update();
                jdbc.sql("INSERT INTO staff_membership (staff_member_id, warehouse_id, created_by) VALUES (?, ?, ?)")
                        .params(addedAgain, warehouse, UUID.randomUUID()).update();
            } finally {
                blocker.commit();
            }
            run.get(30, TimeUnit.SECONDS);
        }

        assertThat(assigneeOf(one)).isEqualTo(back);
        assertThat(assigneeOf(two)).isEqualTo(addedAgain);
        assertThat(reasonsOf(one)).isEmpty();
        assertThat(reasonsOf(two)).isEmpty();
        assertThat(runOf(warehouse)).containsEntry("status", "COMPLETED").containsEntry("reassigned_count", 0);
    }

    // UC-028 AC4 and BR-1: a second instance that ticks while the first one runs does nothing
    @Test
    void uc028_ac4_twoInstances_runTheDayOnce() throws Exception {
        UUID warehouse = warehouse("UTC", "06:00");
        UUID worker = worker(warehouse);
        UUID waiting = task(warehouse, "UNASSIGNED", null);
        at("2030-03-10T06:00:00Z");

        try (var executor = Executors.newVirtualThreadPerTaskExecutor(); Connection blocker = holdDecisionLock()) {
            var first = executor.submit(job::tick);
            try {
                awaitBlockedTransactions(1);
                executor.submit(job::tick).get(20, TimeUnit.SECONDS);
                assertThat(runOf(warehouse)).containsEntry("status", "RUNNING").containsEntry("attempts", 1);
            } finally {
                blocker.commit();
            }
            first.get(30, TimeUnit.SECONDS);
        }

        assertThat(assigneeOf(waiting)).isEqualTo(worker);
        assertThat(reasonsOf(waiting)).containsExactly("START_OF_DAY");
        assertThat(runOf(warehouse)).containsEntry("status", "COMPLETED").containsEntry("attempts", 1);
    }

    // UC-028 AC4 and E2: a crashed run is taken over once the lease has expired, and the old instance stops
    @Test
    void uc028_e2_anExpiredLeaseIsTakenOver() {
        UUID warehouse = warehouse("UTC", "06:00");
        LocalDate date = LocalDate.of(2030, 3, 10);
        Instant start = Instant.parse("2030-03-10T06:00:00Z");
        int crashed = runs.claim(warehouse, date, start, start.plusSeconds(300)).orElseThrow();

        at("2030-03-10T06:04:00Z");
        job.tick();
        assertThat(runOf(warehouse)).containsEntry("status", "RUNNING").containsEntry("attempts", 1);

        at("2030-03-10T06:05:01Z");
        job.tick();
        assertThat(runOf(warehouse)).containsEntry("status", "COMPLETED").containsEntry("attempts", 2);
        assertThat(runs.renew(warehouse, date, crashed, start.plusSeconds(900))).isFalse();
        runs.fail(warehouse, date, crashed, 5, 5, "late");
        assertThat(runOf(warehouse)).containsEntry("status", "COMPLETED").containsEntry("reassigned_count", 0);
    }

    // UC-028 E1 and A2: a failing task stops neither the other tasks nor the other warehouses, and is tried again
    @Test
    void uc028_e1_aFailingTaskFailsTheRunWhichIsReclaimed() {
        UUID broken = warehouse("UTC", "06:00");
        UUID healthy = warehouse("UTC", "06:00");
        UUID worker = worker(broken, healthy);
        UUID failing = task(broken, "UNASSIGNED", null);
        UUID after = task(broken, "UNASSIGNED", null);
        UUID elsewhere = task(healthy, "UNASSIGNED", null);
        executeAsOwner("CREATE FUNCTION test_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "IF NEW.task_id = '" + failing + "' THEN RAISE EXCEPTION 'secret detail'; END IF; RETURN NEW; END $$; "
                + "CREATE TRIGGER test_fail BEFORE INSERT ON task_assignment FOR EACH ROW EXECUTE FUNCTION test_fail()");

        at("2030-03-10T06:00:00Z");
        job.tick();

        assertThat(statusOf(failing)).isEqualTo("UNASSIGNED");
        assertThat(assigneeOf(after)).isEqualTo(worker);
        assertThat(assigneeOf(elsewhere)).isEqualTo(worker);
        assertThat(runOf(healthy)).containsEntry("status", "COMPLETED");
        assertThat(runOf(broken)).containsEntry("status", "FAILED").containsEntry("assigned_count", 1);
        assertThat((String) runOf(broken).get("last_error")).contains(failing.toString())
                .doesNotContain("secret detail");

        executeAsOwner("DROP TRIGGER test_fail ON task_assignment");
        at("2030-03-10T06:01:00Z");
        job.tick();

        assertThat(assigneeOf(failing)).isEqualTo(worker);
        assertThat(runOf(broken)).containsEntry("status", "COMPLETED").containsEntry("attempts", 2)
                .containsEntry("assigned_count", 2).containsEntry("unassigned_count", 0)
                .containsEntry("last_error", null);
    }

    // a warehouse that cannot be evaluated at all does not stop the others
    @Test
    void aBrokenWarehouse_doesNotStopTheOthers() {
        UUID broken = warehouse("Nowhere/Town", "00:00");
        UUID healthy = warehouse("UTC", "00:00");

        at("2030-03-10T06:00:00Z");
        job.tick();

        assertThat(runsOf(broken)).isEmpty();
        assertThat(runOf(healthy)).containsEntry("status", "COMPLETED");
    }

    // UC-028 AC5, AC6, A1, A4: started late runs at once; inactive is skipped until it is active again that day
    @Test
    void uc028_ac5_ac6_lateStartAndInactiveWarehouses() {
        UUID warehouse = warehouse("Europe/Istanbul", "06:00");
        UUID inactive = warehouse("Europe/Istanbul", false);

        at("2030-03-10T06:00:00Z"); // 09:00 local
        job.tick();
        assertThat(runOf(warehouse)).containsEntry("status", "COMPLETED");
        assertThat(runsOf(inactive)).isEmpty();

        // reactivated (or created) during the day: the next tick runs it
        jdbc.sql("UPDATE warehouse SET active = true, deactivated_at = NULL WHERE id = ?").param(inactive).update();
        job.tick();
        assertThat(runOf(inactive)).containsEntry("status", "COMPLETED");
        assertThat(runOf(warehouse)).containsEntry("attempts", 1);
    }

    // UC-028 A3: a later start time or another time zone does not run the same date again
    @Test
    void uc028_a3_changesAfterTheRunDoNotRunTheDateAgain() {
        UUID warehouse = warehouse("UTC", "06:00");
        at("2030-03-10T06:00:00Z");
        job.tick();

        dayStart(warehouse, "08:00");
        at("2030-03-10T08:00:00Z");
        job.tick();
        jdbc.sql("UPDATE warehouse SET time_zone = 'Pacific/Pago_Pago' WHERE id = ?").param(warehouse).update();
        at("2030-03-10T20:00:00Z"); // 09:00 of the same date there
        job.tick();

        assertThat(runOf(warehouse)).containsEntry("attempts", 1);
    }

    // a start time the clock jumps over runs after the jump; a repeated one runs once
    @Test
    void clockChanges() {
        UUID warehouse = warehouse("Europe/Berlin", "02:30");

        at("2030-03-31T00:59:00Z"); // 01:59 CET
        job.tick();
        assertThat(runsOf(warehouse)).isEmpty();
        at("2030-03-31T01:00:00Z"); // 03:00 CEST
        job.tick();
        assertThat(runOf(warehouse)).containsEntry("date", "2030-03-31");

        at("2030-10-27T00:30:00Z"); // 02:30 CEST
        job.tick();
        at("2030-10-27T01:30:00Z"); // 02:30 CET
        job.tick();
        assertThat(runsOf(warehouse)).extracting(run -> run.get("attempts")).containsExactly(1, 1);
    }

    // UC-028 BR-3 and UC-021 BR-3: a member of two warehouses is absent by the date of each
    @Test
    void absenceIsJudgedOnTheDateOfEachWarehouse() {
        UUID east = warehouse("Pacific/Kiritimati", "00:00");
        UUID west = warehouse("Pacific/Pago_Pago", "00:00");
        UUID both = worker(east, west);
        UUID inEast = worker(east);
        worker(west);
        absentOn(both, "2030-03-11");
        UUID eastTask = task(east, "ASSIGNED", both);
        UUID westTask = task(west, "ASSIGNED", both);

        at("2030-03-10T12:00:00Z"); // 11 March in the east, 10 March (01:00) in the west
        job.tick();

        assertThat(assigneeOf(eastTask)).isEqualTo(inEast);
        assertThat(assigneeOf(westTask)).isEqualTo(both);
        assertThat(runOf(east)).containsEntry("date", "2030-03-11");
        assertThat(runOf(west)).containsEntry("date", "2030-03-10");
    }

    @Test
    void manyTasks_areSpreadOverTheWorkers() {
        UUID warehouse = warehouse("UTC", "06:00");
        List<UUID> workers = IntStream.range(0, 4).mapToObj(i -> worker(warehouse)).toList();
        IntStream.range(0, 200).forEach(i -> task(warehouse, "UNASSIGNED", null));

        at("2030-03-10T06:00:00Z");
        job.tick();

        assertThat(runOf(warehouse)).containsEntry("assigned_count", 200).containsEntry("status", "COMPLETED");
        for (UUID worker : workers) {
            assertThat(jdbc.sql("SELECT count(*) FROM task WHERE assignee_staff_member_id = ?").param(worker)
                    .query(Integer.class).single()).isEqualTo(50);
        }
    }

    // data model 4.10: runs are purged after 90 days
    @Test
    void oldRunsArePurged() {
        UUID warehouse = warehouse("UTC", "06:00");
        Instant now = Instant.parse("2030-06-30T03:15:00Z");
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        for (LocalDate date : List.of(today.minusDays(91), today.minusDays(90))) {
            jdbc.sql("INSERT INTO start_of_day_run (warehouse_id, business_date) VALUES (?, ?)")
                    .params(warehouse, date).update();
        }
        CLOCK.now = now;

        retention.purge();

        assertThat(runsOf(warehouse)).extracting(run -> run.get("date"))
                .containsExactly(today.minusDays(90).toString());
    }

    /** The system time until the test sets {@code now}. */
    private static final class MutableClock extends Clock {

        private volatile Instant now;

        @Override public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override public Clock withZone(ZoneId zone) {
            Clock source = this;
            return new Clock() {
                @Override public ZoneId getZone() {
                    return zone;
                }

                @Override public Clock withZone(ZoneId other) {
                    return source.withZone(other);
                }

                @Override public Instant instant() {
                    return source.instant();
                }
            };
        }

        @Override public Instant instant() {
            Instant set = now;
            return set != null ? set : Instant.now();
        }
    }
}
