package com.wfp.warehouse.staff;

import com.wfp.warehouse.staff.dto.AbsenceResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** SQL of {@code staff_absence}. Rows are immutable. */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AbsenceRepository {

    private static final String SELECT = "SELECT id, staff_member_id, from_date, to_date, note, created_at "
            + "FROM staff_absence ";
    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "fromDate", "from_date", "createdAt", "created_at", "id", "id");

    private final JdbcClient jdbc;

    /** True if the member has an absence sharing a day with the range. The caller holds the lock of the member. */
    boolean overlaps(UUID staffMemberId, LocalDate from, LocalDate to) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM staff_absence WHERE staff_member_id = ? "
                        + "AND from_date <= ? AND to_date >= ?)")
                .params(staffMemberId, to, from).query(Boolean.class).single();
    }

    void insert(AbsenceResponse absence, UUID createdBy) {
        jdbc.sql("""
                        INSERT INTO staff_absence (id, staff_member_id, from_date, to_date, note, created_at,
                            created_by)
                        VALUES (:id, :member, :from, :to, :note, :at, :by)""")
                .param("id", absence.id()).param("member", absence.staffMemberId())
                .param("from", absence.fromDate()).param("to", absence.toDate())
                .param("note", absence.note(), Types.VARCHAR).param("at", Timestamp.from(absence.createdAt()))
                .param("by", createdBy).update();
    }

    /** The absence only if it belongs to the member. */
    Optional<AbsenceResponse> find(UUID staffMemberId, UUID absenceId) {
        return jdbc.sql(SELECT + "WHERE id = ? AND staff_member_id = ?").params(absenceId, staffMemberId)
                .query(AbsenceRepository::map).optional();
    }

    void delete(UUID absenceId) {
        jdbc.sql("DELETE FROM staff_absence WHERE id = ?").param(absenceId).update();
    }

    /** Absences sharing a day with {@code [from, to]}; a null bound is open. */
    Page<AbsenceResponse> find(UUID staffMemberId, LocalDate from, LocalDate to, Pageable page) {
        var where = new StringBuilder("WHERE staff_member_id = ?");
        List<Object> params = new ArrayList<>(List.of(staffMemberId));
        if (from != null) {
            where.append(" AND to_date >= ?");
            params.add(from);
        }
        if (to != null) {
            where.append(" AND from_date <= ?");
            params.add(to);
        }
        long total = jdbc.sql("SELECT count(*) FROM staff_absence " + where).params(params)
                .query(Long.class).single();
        var order = new ArrayList<String>();
        for (Sort.Order o : page.getSort()) {
            order.add(SORT_COLUMNS.get(o.getProperty()) + (o.isAscending() ? " ASC" : " DESC"));
        }
        List<Object> all = new ArrayList<>(params);
        all.add(page.getPageSize());
        all.add(page.getOffset());
        var rows = jdbc.sql(SELECT + where + " ORDER BY " + String.join(", ", order) + " LIMIT ? OFFSET ?")
                .params(all).query(AbsenceRepository::map).list();
        return new PageImpl<>(rows, page, total);
    }

    /** The time zones of the member's warehouses. */
    List<String> timeZonesOf(UUID staffMemberId) {
        return jdbc.sql("""
                        SELECT w.time_zone FROM staff_membership m JOIN warehouse w ON w.id = m.warehouse_id
                        WHERE m.staff_member_id = ?""")
                .param(staffMemberId).query(String.class).list();
    }

    private static AbsenceResponse map(ResultSet rs, int row) throws SQLException {
        Instant createdAt = rs.getTimestamp("created_at").toInstant();
        return new AbsenceResponse(rs.getObject("id", UUID.class), rs.getObject("staff_member_id", UUID.class),
                rs.getObject("from_date", LocalDate.class), rs.getObject("to_date", LocalDate.class),
                rs.getString("note"), createdAt);
    }
}
