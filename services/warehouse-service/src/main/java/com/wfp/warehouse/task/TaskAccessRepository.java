package com.wfp.warehouse.task;

import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The staff data that the task actions and lists check, from this service's own tables (ADR-0017 A5). */
@Repository
@RequiredArgsConstructor
class TaskAccessRepository {

    record Staff(UUID id, String status) {
    }

    private final JdbcClient jdbc;

    /** Locks the row until the end of the transaction: changes of the member wait, reads do not. */
    Optional<Staff> lockStaff(UUID id) {
        return staff("SELECT id, status FROM staff_member WHERE id = ? FOR SHARE", id);
    }

    Optional<Staff> lockStaffByUser(UUID userId) {
        return staff("SELECT id, status FROM staff_member WHERE keycloak_user_id = ? FOR SHARE", userId);
    }

    Optional<UUID> activeStaffId(UUID userId) {
        return jdbc.sql("SELECT id FROM staff_member WHERE keycloak_user_id = ? AND status = 'ACTIVE'")
                .param(userId).query(UUID.class).optional();
    }

    boolean isMember(UUID staffMemberId, UUID warehouseId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM staff_membership WHERE staff_member_id = ? "
                        + "AND warehouse_id = ?)")
                .params(staffMemberId, warehouseId).query(Boolean.class).single();
    }

    private Optional<Staff> staff(String sql, UUID id) {
        return jdbc.sql(sql).param(id)
                .query((rs, i) -> new Staff(rs.getObject("id", UUID.class), rs.getString("status"))).optional();
    }
}
