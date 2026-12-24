package com.wfp.warehouse.warehouse;

import java.util.UUID;

/** In-process notification: a warehouse was reactivated (delivered when the transaction has committed). */
public record WarehouseReactivated(UUID warehouseId) {
}
