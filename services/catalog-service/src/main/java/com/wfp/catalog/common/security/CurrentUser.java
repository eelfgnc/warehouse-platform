package com.wfp.catalog.common.security;

import java.util.Set;
import java.util.UUID;

/**
 * The authenticated caller, read only from the validated JWT (api-conventions section 10).
 *
 * @param userId       token {@code sub}
 * @param sellerId     {@code seller_id} claim, only for seller users
 * @param roles        {@code roles} claim
 * @param warehouseIds {@code warehouse_ids} claim, only for staff users (empty = no warehouse access)
 */
public record CurrentUser(UUID userId, UUID sellerId, Set<String> roles, Set<UUID> warehouseIds) {

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public boolean isAdmin() {
        return hasRole(Roles.ADMIN);
    }

    /** Seller users are tenant-scoped: every query and write must use {@link #sellerId()}. Admin wins over other roles. */
    public boolean isSeller() {
        return !isAdmin() && hasRole(Roles.SELLER);
    }

    public boolean isStaff() {
        return isAdmin() || hasRole(Roles.WAREHOUSE_WORKER) || hasRole(Roles.WAREHOUSE_MANAGER);
    }
}
