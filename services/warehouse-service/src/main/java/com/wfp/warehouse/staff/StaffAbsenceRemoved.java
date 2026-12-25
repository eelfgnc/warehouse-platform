package com.wfp.warehouse.staff;

import java.util.List;
import java.util.UUID;

/** Application event, published in the transaction that removes an absence, with the member's warehouses. */
public record StaffAbsenceRemoved(List<UUID> warehouseIds) {
}
