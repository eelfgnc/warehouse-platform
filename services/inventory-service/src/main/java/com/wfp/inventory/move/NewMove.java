package com.wfp.inventory.move;

import com.wfp.inventory.readmodel.TrackingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A checked move, as it is stored. {@code unitIds} is empty for QUANTITY products. */
record NewMove(UUID id, UUID sellerId, UUID productId, String sku, TrackingMode trackingMode, UUID warehouseId,
               UUID fromLocationId, UUID toLocationId, UUID fromStockItemId, UUID toStockItemId, int quantity,
               String note, UUID movedBy, Instant movedAt, List<UUID> unitIds) {
}
