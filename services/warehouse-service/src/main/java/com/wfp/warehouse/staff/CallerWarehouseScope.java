package com.wfp.warehouse.staff;

import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.WarehouseScope;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * The warehouses the caller may see, for every endpoint of this service (ADR-0017 A5). Unlike other services it does
 * not use the {@code warehouse_ids} claim: this service owns the memberships, so a change counts at once. Admins are unrestricted; a caller whose staff record is missing or not {@code ACTIVE}
 * has no scope, even with a token that is still valid (TL-11).
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CallerWarehouseScope {

    private final JdbcClient jdbc;

    /**
     * The scope for a write: a caller without any warehouse, such as a deactivated member with a token that is still
     * valid, is {@code 403} (TL-11).
     */
    public WarehouseScope forWrite(CurrentUser user) {
        WarehouseScope scope = of(user);
        if (scope.isNone()) {
            throw new AccessDeniedException("The caller has no warehouse scope");
        }
        return scope;
    }

    public WarehouseScope of(CurrentUser user) {
        if (user.isAdmin()) {
            return WarehouseScope.UNRESTRICTED;
        }
        if (!user.isStaff()) {
            return WarehouseScope.NONE;
        }
        return WarehouseScope.of(jdbc.sql("""
                        SELECT m.warehouse_id FROM staff_member s
                        JOIN staff_membership m ON m.staff_member_id = s.id
                        WHERE s.keycloak_user_id = ? AND s.status = 'ACTIVE'
                        """)
                .param(user.userId()).query(UUID.class).list());
    }
}
