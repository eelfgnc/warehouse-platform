package com.wfp.inventory.quarantine;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.quarantine.QuarantineReturnService.PickedGoods;
import com.wfp.inventory.readmodel.TrackingMode;
import com.wfp.inventory.stock.StockRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-INVENTORY-016 and UC-INVENTORY-017 for return orders: what is accepted, and in which order it is locked. */
class QuarantineReturnServiceTest {

    private static final Instant AT = Instant.parse("2026-12-25T12:00:00Z");

    private final QuarantineLotRepository lots = mock(QuarantineLotRepository.class);
    private final StockRepository stock = mock(StockRepository.class);
    private final QuarantineEvents events = mock(QuarantineEvents.class);
    private final QuarantineReturnService service = new QuarantineReturnService(lots, stock, events);

    private final UUID order = UUID.randomUUID();
    private final UUID seller = UUID.randomUUID();
    private final UUID unit = UUID.randomUUID();
    private final ReturnShipment shipment = new ReturnShipment(order, "DHL", "T-1", AT);

    /** UC-016 criterion 4 and the lock order: the product, then the lot. */
    @Test
    void picksTheWholeLotUnderItsLocks() {
        var lot = lot(TrackingMode.SERIALIZED);
        when(lots.markReturnPicked(lot.id(), order, AT)).thenReturn(true);
        when(lots.pickUnits(lot, order, AT)).thenReturn(List.of(unit));

        service.pick(lot.id(), order, seller, List.of(goods(lot, 1, List.of(unit))), AT);

        var sequence = inOrder(stock, lots);
        sequence.verify(stock).lockProducts(List.of(lot.productId()), seller);
        sequence.verify(lots).lock(lot.id());
        sequence.verify(lots).markReturnPicked(lot.id(), order, AT);
        sequence.verify(lots).pickUnits(lot, order, AT);
        verifyNoInteractions(events);
    }

    @Test
    void refusesAnUnknownLotAndAnotherSellersLot() {
        var lot = lot(TrackingMode.QUANTITY);

        assertThatThrownBy(() -> service.pick(UUID.randomUUID(), order, seller, List.of(), AT))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> service.ship(lot.id(), order, UUID.randomUUID(), List.of(), "DHL", "T-1", AT))
                .isInstanceOf(NonRetryableEventException.class);

        verifyNoInteractions(stock);
    }

    /** UC-016 E1 and E2: other goods than the lot's, or a lot that cannot be picked. */
    @Test
    void refusesAPickThatDoesNotFitTheLot() {
        var lot = lot(TrackingMode.QUANTITY);
        assertThatThrownBy(() -> service.pick(lot.id(), order, seller, List.of(goods(lot, 1, List.of())), AT))
                .isInstanceOf(NonRetryableEventException.class);
        verify(lots, never()).pickUnits(any(), any(), any());

        when(lots.markReturnPicked(lot.id(), order, AT)).thenReturn(true);
        when(lots.pickUnits(lot, order, AT)).thenReturn(List.of());
        var other = new PickedGoods(lot.productId(), UUID.randomUUID(), 1, List.of());
        for (List<PickedGoods> picked : List.of(List.<PickedGoods>of(), List.of(other),
                List.of(goods(lot, 2, List.of())), List.of(goods(lot, 1, List.of(unit))),
                List.of(goods(lot, 1, List.of()), goods(lot, 1, List.of())))) {
            assertThatThrownBy(() -> service.pick(lot.id(), order, seller, picked, AT))
                    .isInstanceOf(NonRetryableEventException.class);
        }
    }

    /** UC-017 A1 and criterion 2: a QUANTITY lot is closed without units. */
    @Test
    void completesAQuantityLot() {
        var lot = lot(TrackingMode.QUANTITY);
        when(lots.markReturned(lot.id(), shipment)).thenReturn(true);

        service.ship(lot.id(), order, seller, List.of(), "DHL", "T-1", AT);

        verify(lots, never()).returnUnits(any(), any(), any());
        verify(lots).removeReturned(lot, shipment);
        verify(events).returned(lot, shipment);
    }

    /** UC-017 E1 and E2: nothing leaves the total and nothing is reported. */
    @Test
    void refusesAShipmentThatDoesNotFitTheLot() {
        var lot = lot(TrackingMode.SERIALIZED);
        // not waiting for its return, or not picked by this order
        assertThatThrownBy(() -> service.ship(lot.id(), order, seller, List.of(unit), "DHL", "T-1", AT))
                .isInstanceOf(NonRetryableEventException.class);
        when(lots.markReturned(lot.id(), shipment)).thenReturn(true);
        // no unit listed, then a unit that is not PACKED
        assertThatThrownBy(() -> service.ship(lot.id(), order, seller, List.of(), "DHL", "T-1", AT))
                .isInstanceOf(NonRetryableEventException.class);
        when(lots.returnUnits(lot, List.of(unit), shipment)).thenReturn(List.of());
        assertThatThrownBy(() -> service.ship(lot.id(), order, seller, List.of(unit), "DHL", "T-1", AT))
                .isInstanceOf(NonRetryableEventException.class);

        verify(lots, never()).removeReturned(any(), any());
        verifyNoInteractions(events);
    }

    private PickedGoods goods(QuarantineLotRepository.Lot lot, int quantity, List<UUID> units) {
        return new PickedGoods(lot.productId(), lot.locationId(), quantity, units);
    }

    private QuarantineLotRepository.Lot lot(TrackingMode mode) {
        var lot = new QuarantineLotRepository.Lot(UUID.randomUUID(), "QL-00000001", seller, UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), "SKU-1", mode, 1, LotSource.INSPECTION, UUID.randomUUID(),
                "IN-00000001", null, LotStatus.RETURN_REQUESTED, 1);
        when(lots.find(lot.id())).thenReturn(Optional.of(lot));
        when(lots.lock(lot.id())).thenReturn(lot);
        return lot;
    }
}
