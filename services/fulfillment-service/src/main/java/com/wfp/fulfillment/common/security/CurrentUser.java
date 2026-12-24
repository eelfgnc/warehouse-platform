package com.wfp.fulfillment.common.security;

import java.util.Set;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;

/**
 * The authenticated caller, read only from the validated JWT (api-conventions section 10).
 *
 * @param userId       token {@code sub}
 * @param sellerId     {@code seller_id} claim, only for seller users
 * @param roles        {@code roles} claim
 * @param warehouseIds {@code warehouse_ids} claim, only for staff users. Do not use it directly for filtering,
 *                     use {@link #warehouseScope()}.
 */
public record CurrentUser(UUID userId, UUID sellerId, Set<String> roles, Set<UUID> warehouseIds) {

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public boolean isAdmin() {
        return hasRole(Roles.ADMIN);
    }

    /** Seller users are tenant-scoped: every query and write must use {@link #requireSellerId()}. Admin wins over other roles. */
    public boolean isSeller() {
        return !isAdmin() && hasRole(Roles.SELLER);
    }

    public boolean isStaff() {
        return isAdmin() || hasRole(Roles.WAREHOUSE_WORKER) || hasRole(Roles.WAREHOUSE_MANAGER);
    }

    /** Technical caller (client-credentials token of another service), TL-4. */
    public boolean isService() {
        return hasRole(Roles.SERVICE);
    }

    /** The tenant of a seller caller, taken from the token. Never use a seller ID from path, query or body for sellers. */
    public UUID requireSellerId() {
        if (sellerId == null) {
            throw new AccessDeniedException("The token carries no seller_id");
        }
        return sellerId;
    }

    /**
     * Warehouse access (ADR-0017): ADMIN is explicitly unrestricted, WORKER/MANAGER are limited to the claim
     * (missing or empty claim = no access), everybody else has none.
     */
    public WarehouseScope warehouseScope() {
        if (isAdmin()) {
            return WarehouseScope.UNRESTRICTED;
        }
        if (hasRole(Roles.WAREHOUSE_WORKER) || hasRole(Roles.WAREHOUSE_MANAGER)) {
            return WarehouseScope.of(warehouseIds);
        }
        return WarehouseScope.NONE;
    }
}
