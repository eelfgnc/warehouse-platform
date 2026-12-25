package com.wfp.inventory.adjustment;

import com.wfp.inventory.quarantine.RejectionReason;
import com.wfp.inventory.readmodel.TrackingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A checked adjustment, as it is stored and announced. {@code units} is empty for QUANTITY products, {@code damage} is
 * set for {@code DAMAGED} only.
 */
record NewAdjustment(UUID id, UUID sellerId, UUID productId, String sku, TrackingMode trackingMode, UUID warehouseId,
                     UUID locationId, UUID stockItemId, int quantityDelta, AdjustmentReason reason, String note,
                     String sellerNote, UUID adjustedBy, Instant adjustedAt, List<Unit> units, Damage damage) {

    record Unit(UUID id, String barcode, String manufacturerSerial) {
    }

    /** The lot the goods move into; {@code attachmentIds} are stored on that lot. */
    record Damage(RejectionReason reason, UUID quarantineLotId, UUID quarantineLocationId, List<UUID> attachmentIds) {
    }
}
