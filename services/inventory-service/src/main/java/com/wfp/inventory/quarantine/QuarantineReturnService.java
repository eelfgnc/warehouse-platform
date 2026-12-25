package com.wfp.inventory.quarantine;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.readmodel.TrackingMode;
import com.wfp.inventory.stock.StockRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-INVENTORY-016 and UC-INVENTORY-017 for return-to-seller orders, whose goods are those of one quarantine lot.
 * Picking takes them from their location; the lot stays {@code RETURN_REQUESTED} and keeps counting in the seller's
 * quarantined total until the order ships. Sellable stock never changes, so there is no low stock alert.
 *
 * <p>Both run in the transaction of the consumer and lock the product's stock row, then the lot. Anything that does
 * not fit (unknown lot, another seller's, wrong status, picked twice or never, other goods than the lot's) is not
 * retried and changes nothing (TL-9).
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class QuarantineReturnService {

    /** One entry of {@code picked[]}; {@code unitIds} is empty for a product tracked by quantity. */
    public record PickedGoods(UUID productId, UUID locationId, int quantity, List<UUID> unitIds) {
    }

    private final QuarantineLotRepository lots;
    private final StockRepository stock;
    private final QuarantineEvents events;

    /** A return order takes its whole lot from the lot's location, in one step. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void pick(UUID lotId, UUID orderId, UUID sellerId, List<PickedGoods> picked, Instant pickedAt) {
        var lot = lock(lotId, orderId, sellerId);
        Instant at = pickedAt.truncatedTo(ChronoUnit.MILLIS);
        if (!lots.markReturnPicked(lot.id(), orderId, at)) {
            throw new NonRetryableEventException("Order " + orderId + " cannot pick lot " + lotId
                    + ": it is " + lot.status() + " and may have been picked already");
        }
        List<UUID> units = lots.pickUnits(lot, orderId, at);
        if (picked.size() != 1 || !isWholeLot(picked.getFirst(), lot, units)) {
            throw new NonRetryableEventException("The pick of order " + orderId + " differs from lot " + lotId);
        }
    }

    /** Closes the lot with the shipment and reports it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ship(UUID lotId, UUID orderId, UUID sellerId, List<UUID> unitIds, String carrier,
                     String trackingNumber, Instant shippedAt) {
        var lot = lock(lotId, orderId, sellerId);
        var shipment = new ReturnShipment(orderId, carrier, trackingNumber,
                shippedAt.truncatedTo(ChronoUnit.MILLIS));
        if (!lots.markReturned(lot.id(), shipment)) {
            throw new NonRetryableEventException("Order " + orderId + " cannot complete lot " + lotId
                    + ": it is " + lot.status() + " or was not picked by this order");
        }
        int expected = lot.trackingMode() == TrackingMode.SERIALIZED ? lot.quantity() : 0;
        // every unit of the lot, once, and packed
        if (unitIds.size() != expected
                || (expected > 0 && lots.returnUnits(lot, unitIds, shipment).size() != expected)) {
            throw new NonRetryableEventException(
                    "Not every unit of lot " + lotId + " is PACKED for order " + orderId);
        }
        lots.removeReturned(lot, shipment);
        events.returned(lot, shipment);
    }

    private QuarantineLotRepository.Lot lock(UUID lotId, UUID orderId, UUID sellerId) {
        var found = lots.find(lotId)
                .filter(lot -> lot.sellerId().equals(sellerId))
                .orElseThrow(() -> new NonRetryableEventException(
                        "Return order " + orderId + " names no lot " + lotId + " of seller " + sellerId));
        stock.lockProducts(List.of(found.productId()), sellerId);
        return lots.lock(lotId);
    }

    private static boolean isWholeLot(PickedGoods picked, QuarantineLotRepository.Lot lot, List<UUID> units) {
        return picked.productId().equals(lot.productId())
                && picked.locationId().equals(lot.locationId())
                && picked.quantity() == lot.quantity()
                && (lot.trackingMode() != TrackingMode.SERIALIZED || units.size() == lot.quantity())
                && picked.unitIds().size() == units.size()
                && new HashSet<>(picked.unitIds()).equals(new HashSet<>(units));
    }
}
