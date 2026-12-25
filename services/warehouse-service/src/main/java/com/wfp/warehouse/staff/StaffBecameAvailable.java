package com.wfp.warehouse.staff;

import java.util.List;
import java.util.UUID;

/**
 * Application event, published in the transaction that makes an active worker a candidate again (reactivation, role
 * change from manager), with the warehouses of the member.
 */
public record StaffBecameAvailable(List<UUID> warehouseIds) {
}
