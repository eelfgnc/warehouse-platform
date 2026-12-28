package com.wfp.inventory.adjustment;

import com.wfp.inventory.readmodel.TrackingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A checked adjustment, as it is stored and announced. {@code units} is empty for QUANTITY products. */
record NewAdjustment(UUID id, UUID sellerId, UUID productId, String sku, TrackingMode trackingMode, UUID warehouseId,
                     UUID locationId, UUID stockItemId, int quantityDelta, AdjustmentReason reason, String note,
                     String sellerNote, UUID adjustedBy, Instant adjustedAt, List<Unit> units) {

    record Unit(UUID id, String barcode, String manufacturerSerial) {
    }
}
