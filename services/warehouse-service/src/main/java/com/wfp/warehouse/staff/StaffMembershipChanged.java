package com.wfp.warehouse.staff;

import java.util.Set;
import java.util.UUID;

/** Application event, published in the transaction that changes the warehouses of a member. */
public record StaffMembershipChanged(UUID staffMemberId, Set<UUID> addedWarehouseIds, Set<UUID> removedWarehouseIds) {
}
