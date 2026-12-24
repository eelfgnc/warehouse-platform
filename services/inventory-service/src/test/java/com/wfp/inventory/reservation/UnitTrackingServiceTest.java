package com.wfp.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.reservation.ConsumptionRepository.OutboundUnit;
import com.wfp.inventory.unit.UnitHistoryCause;
import com.wfp.inventory.unit.UnitStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-INVENTORY-017 for standard orders. */
class UnitTrackingServiceTest {

    private static final Instant AT = Instant.parse("2026-12-24T12:00:00Z");

    private final ReservationRepository reservations = mock(ReservationRepository.class);
    private final ConsumptionRepository repository = mock(ConsumptionRepository.class);
    private final UnitTrackingService service = new UnitTrackingService(reservations, repository);

    private final UUID order = UUID.randomUUID();
    private final UUID seller = UUID.randomUUID();
    private final OutboundUnit unit = new OutboundUnit(UUID.randomUUID(), UUID.randomUUID());

    /** Criterion 1: packed moves PICKED units, under the order lock. */
    @Test
    void packedMovesPickedUnits() {
        when(repository.lockUnitsOfOrder(List.of(unit.id()), order, seller, UnitStatus.PICKED))
                .thenReturn(List.of(unit));

        service.packed(new OrderPacked(order, seller, OrderToReserve.OrderType.STANDARD, List.of(unit.id()), AT));

        var sequence = inOrder(reservations, repository);
        sequence.verify(reservations).lockOrder(order);
        sequence.verify(repository).lockUnitsOfOrder(List.of(unit.id()), order, seller, UnitStatus.PICKED);
        sequence.verify(repository).moveUnit(unit, order, seller, UnitStatus.PICKED, UnitStatus.PACKED,
                UnitHistoryCause.PACKED, AT);
    }

    /** E1: one unit short, and no unit is moved. */
    @Test
    void shippedMovesNothingUnlessEveryUnitIsPacked() {
        List<UUID> listed = List.of(unit.id(), UUID.randomUUID());
        when(repository.lockUnitsOfOrder(listed, order, seller, UnitStatus.PACKED)).thenReturn(List.of(unit));

        assertThatThrownBy(() -> service.shipped(
                new OrderShipped(order, seller, OrderToReserve.OrderType.STANDARD, listed, AT)))
                .isInstanceOf(NonRetryableEventException.class);

        verify(repository).lockUnitsOfOrder(listed, order, seller, UnitStatus.PACKED);
        verifyNoMoreInteractions(repository);
    }

    /** A1 and return orders (#144). */
    @Test
    void nothingIsReadForNoUnitsOrAReturnShipment() {
        service.packed(new OrderPacked(order, seller, OrderToReserve.OrderType.STANDARD, List.of(), AT));
        assertThatThrownBy(() -> service.shipped(
                new OrderShipped(order, seller, OrderToReserve.OrderType.RETURN_TO_SELLER, List.of(), AT)))
                .isInstanceOf(NonRetryableEventException.class);

        verifyNoInteractions(reservations, repository);
    }
}
