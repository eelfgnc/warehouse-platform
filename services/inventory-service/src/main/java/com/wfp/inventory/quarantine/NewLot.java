package com.wfp.inventory.quarantine;

import com.wfp.inventory.readmodel.TrackingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A lot that is being created, from one rejected inspection line or from a {@code DAMAGED} adjustment.
 *
 * @param createdBy null for a system action
 */
record NewLot(UUID id, String lotNumber, UUID sellerId, UUID productId, String sku, TrackingMode trackingMode,
              UUID warehouseId, QuarantineLotRepository.Location location, int quantity, Source source,
              List<InspectionCompleted.Rejection> reasons, List<UUID> attachmentIds,
              List<InspectionCompleted.Unit> units, Instant createdAt, UUID createdBy) {

    /** Where the goods come from: the columns of the other source are null. */
    record Source(LotSource type, UUID shipmentId, String shipmentNumber, UUID shipmentLineId, UUID adjustmentId) {

        static Source inspection(UUID shipmentId, String shipmentNumber, UUID lineId) {
            return new Source(LotSource.INSPECTION, shipmentId, shipmentNumber, lineId, null);
        }

        static Source adjustment(UUID adjustmentId) {
            return new Source(LotSource.ADJUSTMENT, null, null, null, adjustmentId);
        }
    }
}
