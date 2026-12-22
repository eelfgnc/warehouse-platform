package com.wfp.warehouse.common.security;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The warehouses a caller may see (ADR-0017, api-conventions section 10). Deny by default: only an explicit
 * {@link #UNRESTRICTED} (ADMIN) allows everything; an empty set allows nothing. Services with warehouse-scoped
 * data must filter every read and write through this type, never with a plain "is the claim empty" check.
 */
public final class WarehouseScope {

    /** ADMIN: no warehouse restriction. */
    public static final WarehouseScope UNRESTRICTED = new WarehouseScope(true, Set.of());
    /** No warehouse access at all. */
    public static final WarehouseScope NONE = new WarehouseScope(false, Set.of());

    private final boolean unrestricted;
    private final Set<UUID> warehouseIds;

    private WarehouseScope(boolean unrestricted, Set<UUID> warehouseIds) {
        this.unrestricted = unrestricted;
        this.warehouseIds = warehouseIds;
    }

    /** Scope of exactly these warehouses; an empty collection means no access. */
    public static WarehouseScope of(Collection<UUID> warehouseIds) {
        return warehouseIds.isEmpty() ? NONE : new WarehouseScope(false, Set.copyOf(warehouseIds));
    }

    public boolean isUnrestricted() {
        return unrestricted;
    }

    public boolean isNone() {
        return !unrestricted && warehouseIds.isEmpty();
    }

    /** Warehouses to filter queries by. Only meaningful when {@link #isUnrestricted()} is false. */
    public Set<UUID> warehouseIds() {
        return warehouseIds;
    }

    public boolean canAccess(UUID warehouseId) {
        return unrestricted || warehouseIds.contains(warehouseId);
    }

    /** The requested warehouses the caller may see. A request outside the scope yields an empty set (empty page, not an error). */
    public Set<UUID> intersect(Collection<UUID> requested) {
        if (unrestricted) {
            return Set.copyOf(requested);
        }
        return requested.stream().filter(warehouseIds::contains).collect(Collectors.toUnmodifiableSet());
    }
}
