package com.wfp.inventory.reservation;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.quarantine.QuarantineReturnService;
import com.wfp.inventory.reservation.ConsumptionRepository.OutboundUnit;
import com.wfp.inventory.unit.UnitHistoryCause;
import com.wfp.inventory.unit.UnitStatus;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-INVENTORY-017: serialized units follow packing and shipping. Either every listed unit moves or none. Packing, and
 * shipping a standard order, change no counter (the stock left at picking), so no product is locked: the order, then
 * the units by ID. Shipping a return-to-seller order closes its lot ({@link QuarantineReturnService}).
 */
@Service
@RequiredArgsConstructor
class UnitTrackingService {

    private final ReservationRepository reservations;
    private final ConsumptionRepository repository;
    private final QuarantineReturnService returns;

    @Transactional(propagation = Propagation.MANDATORY)
    public void packed(OrderPacked event) {
        move(event.orderId(), event.sellerId(), event.unitIds(), UnitStatus.PICKED, UnitStatus.PACKED,
                UnitHistoryCause.PACKED, event.packedAt());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void shipped(OrderShipped event) {
        if (event.orderType() == OrderToReserve.OrderType.RETURN_TO_SELLER) {
            returns.ship(event.quarantineLotId(), event.orderId(), event.sellerId(), event.unitIds(),
                    event.carrier(), event.trackingNumber(), event.shippedAt());
            return;
        }
        move(event.orderId(), event.sellerId(), event.unitIds(), UnitStatus.PACKED, UnitStatus.SHIPPED,
                UnitHistoryCause.SHIPPED, event.shippedAt());
    }

    private void move(UUID orderId, UUID sellerId, List<UUID> unitIds, UnitStatus from, UnitStatus to,
                      UnitHistoryCause cause, Instant at) {
        if (unitIds.isEmpty()) {
            return; // only products tracked by quantity (A1)
        }
        reservations.lockOrder(orderId);
        List<OutboundUnit> units = repository.lockUnitsOfOrder(unitIds, orderId, sellerId, from);
        // a unit that is missing, repeated, of another order or seller, or in another status (E1)
        if (units.size() != unitIds.size()) {
            throw new NonRetryableEventException(
                    "Not every listed unit of order " + orderId + " is " + from);
        }
        units.forEach(unit -> repository.moveUnit(unit, orderId, sellerId, from, to, cause,
                at.truncatedTo(ChronoUnit.MILLIS)));
    }
}
