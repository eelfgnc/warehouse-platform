package com.wfp.warehouse.task;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * SQL of {@code start_of_day_run}. Every statement is its own transaction. The number of the attempt is the token of
 * the claim: once another instance has taken the run over, the former one can no longer write it.
 */
@Repository
@RequiredArgsConstructor
class StartOfDayRunRepository {

    private static final String HELD =
            " WHERE warehouse_id = :warehouse AND business_date = :date AND attempts = :attempt AND status = 'RUNNING'";

    private final JdbcClient jdbc;

    /**
     * Claims the run of a warehouse and date: a new one, a failed one, or one whose lease has expired.
     *
     * @return the number of this attempt, empty if the run is completed or another instance holds it
     */
    Optional<Integer> claim(UUID warehouseId, LocalDate date, Instant now, Instant leaseUntil) {
        return jdbc.sql("""
                        INSERT INTO start_of_day_run AS r (warehouse_id, business_date, started_at, lease_until)
                        VALUES (:warehouse, :date, :now, :lease)
                        ON CONFLICT (warehouse_id, business_date) DO UPDATE
                            SET status = 'RUNNING', attempts = r.attempts + 1, started_at = :now, lease_until = :lease
                            WHERE r.status = 'FAILED' OR (r.status = 'RUNNING' AND r.lease_until < :now)
                        RETURNING attempts""")
                .param("warehouse", warehouseId).param("date", date).param("now", Timestamp.from(now))
                .param("lease", Timestamp.from(leaseUntil))
                .query(Integer.class).optional();
    }

    /** @return false if the run was taken over */
    boolean renew(UUID warehouseId, LocalDate date, int attempt, Instant leaseUntil) {
        return jdbc.sql("UPDATE start_of_day_run SET lease_until = :lease" + HELD)
                .param("lease", Timestamp.from(leaseUntil))
                .param("warehouse", warehouseId).param("date", date).param("attempt", attempt).update() == 1;
    }

    /** The counters add up over the attempts of the day; the unassigned tasks are those of this moment. */
    void complete(UUID warehouseId, LocalDate date, int attempt, int reassigned, int assigned, Instant now) {
        finish(warehouseId, date, attempt, reassigned, assigned, "COMPLETED", now, null);
    }

    void fail(UUID warehouseId, LocalDate date, int attempt, int reassigned, int assigned, String error) {
        finish(warehouseId, date, attempt, reassigned, assigned, "FAILED", null, error);
    }

    private void finish(UUID warehouseId, LocalDate date, int attempt, int reassigned, int assigned, String status,
                        Instant completedAt, String error) {
        jdbc.sql("""
                        UPDATE start_of_day_run SET status = :status, completed_at = :completed,
                            lease_until = NULL, reassigned_count = reassigned_count + :reassigned,
                            assigned_count = assigned_count + :assigned,
                            unassigned_count = (SELECT count(*) FROM task t
                                WHERE t.warehouse_id = :warehouse AND t.status = 'UNASSIGNED'),
                            last_error = left(CAST(:error AS varchar), 1000)""" + HELD)
                .param("status", status)
                .param("completed", completedAt == null ? null : Timestamp.from(completedAt), Types.TIMESTAMP)
                .param("reassigned", reassigned).param("assigned", assigned).param("error", error)
                .param("warehouse", warehouseId).param("date", date).param("attempt", attempt).update();
    }
}
