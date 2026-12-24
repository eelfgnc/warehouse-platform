package com.wfp.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.reservation.ReservationRepository.AllocatedItem;
import com.wfp.inventory.reservation.ReservationRepository.AllocatedUnit;
import com.wfp.inventory.reservation.ReservationRepository.Reservation;
import com.wfp.inventory.reservation.ReservationRepository.ReservationStatus;
import com.wfp.inventory.stock.StockRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-INVENTORY-015: when something is released, and in which order it is locked. */
class ReleaseServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");

    private final StockRepository stock = mock(StockRepository.class);
    private final ReservationRepository repository = mock(ReservationRepository.class);
    private final ReservationEvents events = mock(ReservationEvents.class);
    private final ReleaseService service =
            new ReleaseService(stock, repository, events, Clock.fixed(NOW, ZoneOffset.UTC));

    private final CancelledOrder order = new CancelledOrder(UUID.randomUUID(), UUID.randomUUID());
    private final Reservation reservation = new Reservation(UUID.randomUUID(), order.sellerId(), UUID.randomUUID());
    private final UUID product = UUID.randomUUID();

    /** A1: the cancellation is remembered, under the order lock. */
    @Test
    void anOrderWithoutReservationIsRememberedAsCancelled() {
        when(repository.reservationOfOrder(order.orderId())).thenReturn(Optional.empty());

        service.release(order);

        var sequence = inOrder(repository);
        sequence.verify(repository).lockOrder(order.orderId());
        sequence.verify(repository).reservationOfOrder(order.orderId());
        sequence.verify(repository).insertCancellation(order.orderId(), order.sellerId());
        verifyNoInteractions(stock, events);
    }

    /** A3. */
    @Test
    void aReleasedReservationIsLeftAlone() {
        found(ReservationStatus.RELEASED);

        service.release(order);

        verify(repository, never()).lockAllocatedItems(any());
        verify(repository, never()).insertCancellation(any(), any());
        verifyNoInteractions(events);
    }

    /** E1. */
    @Test
    void aConsumedReservationCannotBeReleased() {
        found(ReservationStatus.CONSUMED);

        assertThatThrownBy(() -> service.release(order)).isInstanceOf(NonRetryableEventException.class);

        verify(repository, never()).lockAllocatedItems(any());
        verifyNoInteractions(events);
    }

    @Test
    void aForeignSellerIsRefused() {
        found(ReservationStatus.ACTIVE);

        assertThatThrownBy(() -> service.release(new CancelledOrder(order.orderId(), UUID.randomUUID())))
                .isInstanceOf(NonRetryableEventException.class);

        verifyNoInteractions(stock, events);
    }

    /** BR-1 and lock order: the status is read under the product lock, the product total falls once by the sum. */
    @Test
    void releasesEveryAllocationUnderTheProductLock() {
        found(ReservationStatus.ACTIVE);
        AllocatedItem first = item(2, false);
        AllocatedItem second = item(3, false);
        when(repository.lockAllocatedItems(reservation.id())).thenReturn(List.of(first, second));

        service.release(order);

        var sequence = inOrder(stock, repository, events);
        sequence.verify(stock).lockProducts(List.of(product), order.sellerId());
        sequence.verify(repository).status(reservation.id());
        sequence.verify(repository).lockAllocatedItems(reservation.id());
        sequence.verify(repository).lockAllocatedUnits(reservation.id());
        sequence.verify(repository).releaseStockItem(reservation, first, NOW);
        sequence.verify(repository).releaseStockItem(reservation, second, NOW);
        sequence.verify(repository).releaseProductStock(product, 5);
        sequence.verify(repository).markReleased(reservation.id(), NOW);
        sequence.verify(events).released(reservation.id(), order.orderId(), order.sellerId(),
                reservation.warehouseId(), NOW);
    }

    /** BR-1: a serialized allocation must have as many units as it counts. */
    @Test
    void aSerializedAllocationWithMissingUnitsAborts() {
        found(ReservationStatus.ACTIVE);
        AllocatedItem item = item(2, true);
        when(repository.lockAllocatedItems(reservation.id())).thenReturn(List.of(item));
        when(repository.lockAllocatedUnits(reservation.id()))
                .thenReturn(List.of(new AllocatedUnit(item.allocationId(), UUID.randomUUID())));

        assertThatThrownBy(() -> service.release(order)).isInstanceOf(NonRetryableEventException.class);

        verify(repository, never()).markReleased(any(), any());
        verifyNoInteractions(events);
    }

    private void found(ReservationStatus status) {
        when(repository.reservationOfOrder(order.orderId())).thenReturn(Optional.of(reservation));
        when(repository.allocatedProducts(reservation.id())).thenReturn(List.of(product));
        when(repository.status(reservation.id())).thenReturn(status);
    }

    private AllocatedItem item(int quantity, boolean serialized) {
        return new AllocatedItem(UUID.randomUUID(), product, UUID.randomUUID(), UUID.randomUUID(), quantity,
                serialized);
    }
}
