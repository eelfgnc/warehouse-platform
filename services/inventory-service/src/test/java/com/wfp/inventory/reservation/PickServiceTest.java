package com.wfp.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.quarantine.QuarantineReturnService;
import com.wfp.inventory.reservation.OrderPicked.Picked;
import com.wfp.inventory.reservation.ReservationRepository.AllocatedItem;
import com.wfp.inventory.reservation.ReservationRepository.Reservation;
import com.wfp.inventory.reservation.ReservationRepository.ReservationStatus;
import com.wfp.inventory.stock.StockRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** UC-INVENTORY-016: when stock is consumed, and in which order it is locked. */
class PickServiceTest {

    private static final Instant AT = Instant.parse("2026-12-24T12:00:00Z");

    private final StockRepository stock = mock(StockRepository.class);
    private final ReservationRepository reservations = mock(ReservationRepository.class);
    private final ConsumptionRepository repository = mock(ConsumptionRepository.class);
    private final QuarantineReturnService returns = mock(QuarantineReturnService.class);
    private final PickService service = new PickService(stock, reservations, repository, returns);

    private final UUID order = UUID.randomUUID();
    private final Reservation reservation = new Reservation(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    private final UUID product = UUID.randomUUID();
    private final UUID lot = UUID.randomUUID();
    private final AllocatedItem first = item(2);
    private final AllocatedItem second = item(3);

    /** BR-3 and the lock order: the status is read under the product lock, the product total falls once by the sum. */
    @Test
    void consumesEveryAllocationUnderTheProductLock() {
        found(ReservationStatus.ACTIVE);

        service.consume(picked(reservation.sellerId(), OrderToReserve.OrderType.STANDARD));

        var sequence = inOrder(stock, reservations, repository);
        sequence.verify(reservations).lockOrder(order);
        sequence.verify(stock).lockProducts(List.of(product), reservation.sellerId());
        sequence.verify(reservations).status(reservation.id());
        sequence.verify(reservations).lockAllocatedItems(reservation.id());
        sequence.verify(reservations).lockAllocatedUnits(reservation.id());
        sequence.verify(repository).pickStockItem(reservation, order, first, AT);
        sequence.verify(repository).pickStockItem(reservation, order, second, AT);
        sequence.verify(repository).pickProductStock(product, 5);
        sequence.verify(repository).markConsumed(reservation.id(), AT);
    }

    /** E2. */
    @ParameterizedTest
    @EnumSource(value = ReservationStatus.class, names = {"CONSUMED", "RELEASED"})
    void aReservationThatIsNotActiveCannotBeConsumed(ReservationStatus status) {
        found(status);

        assertThatThrownBy(() -> service.consume(picked(reservation.sellerId(), OrderToReserve.OrderType.STANDARD)))
                .isInstanceOf(NonRetryableEventException.class);

        verifyNoInteractions(repository);
    }

    /** E2 and tenancy: nothing is locked or written. */
    @Test
    void anUnknownOrderOrForeignSellerIsRefused() {
        OrderPicked unknown = picked(reservation.sellerId(), OrderToReserve.OrderType.STANDARD);
        assertThatThrownBy(() -> service.consume(unknown)).isInstanceOf(NonRetryableEventException.class);
        found(ReservationStatus.ACTIVE);
        assertThatThrownBy(() -> service.consume(picked(UUID.randomUUID(), OrderToReserve.OrderType.STANDARD)))
                .isInstanceOf(NonRetryableEventException.class);

        verify(stock, never()).lockProducts(any(), any());
        verify(repository, never()).pickProductStock(any(), anyInt());
        verifyNoInteractions(repository);
    }

    /** UC-016 criterion 4: a return order picks from its quarantine lot, not from a reservation. */
    @Test
    void aReturnOrderPicksItsLot() {
        OrderPicked event = picked(reservation.sellerId(), OrderToReserve.OrderType.RETURN_TO_SELLER);

        service.consume(event);

        verify(returns).pick(event.quarantineLotId(), order, reservation.sellerId(), List.of(
                new QuarantineReturnService.PickedGoods(product, first.locationId(), 2, List.of()),
                new QuarantineReturnService.PickedGoods(product, second.locationId(), 3, List.of())), AT);
        verifyNoInteractions(stock, reservations, repository);
    }

    private void found(ReservationStatus status) {
        when(reservations.reservationOfOrder(order)).thenReturn(Optional.of(reservation));
        when(reservations.allocatedProducts(reservation.id())).thenReturn(List.of(product));
        when(reservations.status(reservation.id())).thenReturn(status);
        when(reservations.lockAllocatedItems(reservation.id())).thenReturn(List.of(first, second));
    }

    private OrderPicked picked(UUID seller, OrderToReserve.OrderType type) {
        return new OrderPicked(order, seller, type, lot, List.of(
                new Picked(product, first.locationId(), 2, List.of()),
                new Picked(product, second.locationId(), 3, List.of())), AT);
    }

    private AllocatedItem item(int quantity) {
        return new AllocatedItem(UUID.randomUUID(), product, UUID.randomUUID(), UUID.randomUUID(), quantity, false);
    }
}
