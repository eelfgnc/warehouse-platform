package com.wfp.inventory.quarantine;

import com.wfp.inventory.readmodel.TrackingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Sellable goods that a manager found damaged, for the lot of their {@code DAMAGED} adjustment (UC-INVENTORY-009).
 *
 * @param sellerNote the only text the seller sees; never the staff note of the adjustment (PO-1)
 * @param units      empty for QUANTITY products
 */
public record DamagedGoods(UUID lotId, UUID adjustmentId, UUID sellerId, UUID productId, String sku,
                           TrackingMode trackingMode, UUID warehouseId, UUID quarantineLocationId, int quantity,
                           RejectionReason reason, String sellerNote, List<UUID> attachmentIds, List<Unit> units,
                           UUID createdBy, Instant createdAt) {

    public record Unit(UUID unitId, String barcode, String manufacturerSerial) {
    }
}
