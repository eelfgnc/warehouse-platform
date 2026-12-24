package com.wfp.inventory.reservation;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.reservation.ReservationRepository.AllocatedItem;
import com.wfp.inventory.reservation.ReservationRepository.AllocatedUnit;
import com.wfp.inventory.reservation.ReservationRepository.Reservation;
import com.wfp.inventory.reservation.ReservationRepository.ReservationStatus;
import com.wfp.inventory.stock.StockRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-INVENTORY-015: gives back the stock of a cancelled order. No low-stock evaluation yet (issue #136).
 *
 * <p>Same lock order as the reservation: the order, then product totals by product ID, then stock items by ID, then
 * units by ID. The status of the reservation is read after the product locks, so it is released only once. An order
 * without a reservation is remembered as cancelled, so a late or replayed event never reserves it.
 */
@Service
@RequiredArgsConstructor
@Slf4j
class ReleaseService {

    private final StockRepository stock;
    private final ReservationRepository repository;
    private final ReservationEvents events;
    private final Clock clock;

    /** Runs in the transaction of the consumer, so a failure also rolls back the inbox row. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(CancelledOrder order) {
        repository.lockOrder(order.orderId());
        Reservation reservation = repository.reservationOfOrder(order.orderId()).orElse(null);
        if (reservation == null) {
            repository.insertCancellation(order.orderId(), order.sellerId());
            log.info("Order {} has no reservation, nothing to release", order.orderId()); // A1
            return;
        }
        if (!reservation.sellerId().equals(order.sellerId())) {
            throw new NonRetryableEventException(
                    "Order " + order.orderId() + " does not belong to seller " + order.sellerId());
        }
        stock.lockProducts(repository.allocatedProducts(reservation.id()), reservation.sellerId());
        ReservationStatus status = repository.status(reservation.id());
        if (status == ReservationStatus.RELEASED) {
            log.info("Reservation of order {} is released already", order.orderId()); // A3
            return;
        }
        if (status == ReservationStatus.CONSUMED) {
            throw new NonRetryableEventException(
                    "Order " + order.orderId() + " was cancelled after its reservation was consumed"); // E1
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        releaseAllocations(reservation, now);
        repository.markReleased(reservation.id(), now);
        events.released(reservation.id(), order.orderId(), reservation.sellerId(), reservation.warehouseId(), now);
    }

    private void releaseAllocations(Reservation reservation, Instant now) {
        List<AllocatedItem> items = repository.lockAllocatedItems(reservation.id());
        Map<UUID, List<AllocatedUnit>> units = repository.lockAllocatedUnits(reservation.id()).stream()
                .collect(Collectors.groupingBy(AllocatedUnit::allocationId));
        Map<UUID, Integer> perProduct = new LinkedHashMap<>();
        for (AllocatedItem item : items) {
            List<AllocatedUnit> own = units.getOrDefault(item.allocationId(), List.of());
            if (item.serialized() && own.size() != item.quantity()) {
                throw new NonRetryableEventException("Allocation " + item.allocationId() + " of " + item.quantity()
                        + " units has " + own.size() + " units");
            }
            repository.releaseStockItem(reservation, item, now);
            own.forEach(unit -> repository.releaseUnit(unit.unitId(), reservation, item.locationId(), now));
            perProduct.merge(item.productId(), item.quantity(), Integer::sum);
        }
        perProduct.forEach(repository::releaseProductStock);
    }
}
