package com.wfp.fulfillment.order;

import static java.util.Objects.requireNonNull;

import com.wfp.fulfillment.order.ReservationResult.Allocation;
import com.wfp.fulfillment.order.ReservationResult.Unit;
import com.wfp.fulfillment.order.dto.Recipient;
import com.wfp.fulfillment.readmodel.TrackingMode;
import java.util.List;
import java.util.UUID;

/**
 * What is read from {@code inventory.QuarantineDispositionDecided.v1} (architecture/services/events.md). Only a
 * return to the seller needs the lot: of a disposal just the lot and the decision are looked at. A missing field, an
 * unknown enum value or a value that does not fit its column fails the mapping, so the event is dead-lettered without
 * retries (TL-9). The recipient is checked by {@link ReturnOrderService}. It is personal data: the record prints it
 * hidden.
 *
 * @param decidedByUserId a user ID or a {@code system:} actor (ADR-0018)
 */
record QuarantineDisposition(UUID lotId, String lotNumber, UUID sellerId, UUID warehouseId, UUID locationId,
                             String locationCode, UUID productId, String sku, TrackingMode trackingMode,
                             Integer quantity, List<Unit> units, Decision decision, Recipient returnRecipient,
                             String decidedByUserId) {

    enum Decision {
        DISPOSE,
        RETURN_TO_SELLER
    }

    /** The limit of an order line (TL-12). */
    private static final int MAX_QUANTITY = 100_000;

    QuarantineDisposition {
        requireNonNull(lotId, "lotId");
        requireNonNull(decision, "decision");
        units = units == null ? List.of() : List.copyOf(units);
        if (decision == Decision.RETURN_TO_SELLER) {
            requireNonNull(lotNumber, "lotNumber");
            requireNonNull(sellerId, "sellerId");
            requireNonNull(warehouseId, "warehouseId");
            requireNonNull(trackingMode, "trackingMode");
            requireNonNull(returnRecipient, "returnRecipient");
            requireNonNull(decidedByUserId, "decidedByUserId");
            // checks the goods and their place
            new Allocation(productId, sku, locationId, locationCode, quantity, units);
            require(quantity <= MAX_QUANTITY, "quantity");
            require(units.size() == (trackingMode == TrackingMode.SERIALIZED ? quantity : 0), "units");
            require(units.stream().map(Unit::unitId).distinct().count() == units.size()
                    && units.stream().map(Unit::barcode).distinct().count() == units.size(), "units");
        }
    }

    /** The pick list of the return order: exactly the lot (BR-3). */
    Allocation allocation() {
        return new Allocation(productId, sku, locationId, locationCode, quantity, units);
    }

    private static void require(boolean condition, String field) {
        if (!condition) {
            throw new IllegalArgumentException(field);
        }
    }
}
