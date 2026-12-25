package com.wfp.inventory.reservation;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.quarantine.QuarantineReturnService;
import com.wfp.inventory.reservation.ReservationRepository.AllocatedItem;
import com.wfp.inventory.reservation.ReservationRepository.AllocatedUnit;
import com.wfp.inventory.reservation.ReservationRepository.Reservation;
import com.wfp.inventory.reservation.ReservationRepository.ReservationStatus;
import com.wfp.inventory.stock.StockRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-INVENTORY-016: the picked goods leave their location. Those of a return-to-seller order come from a quarantine
 * lot, not from the stock ({@link QuarantineReturnService}). Those of a standard order leave the stock;
 * {@code available} does not change, so there is nothing to evaluate for low stock. Nothing is published or audited.
 *
 * <p>For a standard order, same lock order as the reservation and the release: the order, then product totals by product ID, then stock items
 * by ID, then units by ID.
 */
@Service
@RequiredArgsConstructor
class PickService {

    private final StockRepository stock;
    private final ReservationRepository reservations;
    private final ConsumptionRepository repository;
    private final QuarantineReturnService returns;

    /** Runs in the transaction of the consumer, so a failure also rolls back the inbox row. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(OrderPicked event) {
        if (event.orderType() == OrderToReserve.OrderType.RETURN_TO_SELLER) {
            returns.pick(event.quarantineLotId(), event.orderId(), event.sellerId(),
                    event.picked().stream().map(p -> new QuarantineReturnService.PickedGoods(
                            p.productId(), p.locationId(), p.quantity(), p.unitIds())).toList(),
                    event.pickedAt());
            return;
        }
        reservations.lockOrder(event.orderId());
        Reservation reservation = reservations.reservationOfOrder(event.orderId())
                .orElseThrow(() -> new NonRetryableEventException(
                        "Order " + event.orderId() + " was picked without a reservation"));
        if (!reservation.sellerId().equals(event.sellerId())) {
            throw new NonRetryableEventException(
                    "Order " + event.orderId() + " does not belong to seller " + event.sellerId());
        }
        stock.lockProducts(reservations.allocatedProducts(reservation.id()), reservation.sellerId());
        ReservationStatus status = reservations.status(reservation.id());
        if (status != ReservationStatus.ACTIVE) {
            throw new NonRetryableEventException(
                    "Order " + event.orderId() + " was picked but its reservation is " + status);
        }
        List<AllocatedItem> items = reservations.lockAllocatedItems(reservation.id());
        List<AllocatedUnit> units = reservations.lockAllocatedUnits(reservation.id());
        if (!PickCheck.matches(items, units, event.picked())) {
            throw new NonRetryableEventException(
                    "The pick of order " + event.orderId() + " differs from its reservation");
        }
        Instant at = event.pickedAt().truncatedTo(ChronoUnit.MILLIS);
        Map<UUID, Integer> perProduct = new LinkedHashMap<>();
        for (AllocatedItem item : items) {
            repository.pickStockItem(reservation, event.orderId(), item, at);
            perProduct.merge(item.productId(), item.quantity(), Integer::sum);
        }
        units.forEach(unit -> repository.pickUnit(unit.unitId(), reservation, event.orderId(), at));
        perProduct.forEach(repository::pickProductStock);
        repository.markConsumed(reservation.id(), at);
    }
}
