package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.wfp.fulfillment.common.inbox.NonRetryableEventException;
import com.wfp.fulfillment.order.QuarantineDisposition.Decision;
import com.wfp.fulfillment.order.dto.Recipient;
import com.wfp.fulfillment.readmodel.ProductSummaryStore;
import com.wfp.fulfillment.readmodel.TrackingMode;
import jakarta.validation.Validation;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The rules of UC-FULFILLMENT-007 that are decided before anything is stored. */
class ReturnOrderServiceTest {

    private final FulfillmentOrderRepository orders = mock(FulfillmentOrderRepository.class);
    private final ProductSummaryStore products = mock(ProductSummaryStore.class);
    private final PickListRepository pickList = mock(PickListRepository.class);
    private final OrderNumbers numbers = mock(OrderNumbers.class);
    private final OrderEvents events = mock(OrderEvents.class);
    private final ReturnOrderService service = new ReturnOrderService(orders, products, pickList, numbers, events,
            Validation.buildDefaultValidatorFactory().getValidator(), null);

    private static QuarantineDisposition lot(Decision decision, String email) {
        var recipient = new Recipient("Testy Exampleton", "+15550100199", email,
                new Recipient.Address("1 Imaginary Lane", null, "Nowhereville", null, null, "US"));
        return new QuarantineDisposition(UUID.randomUUID(), "QL-00000001", UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "Q-01", UUID.randomUUID(), "SKU", TrackingMode.QUANTITY, 1, List.of(), decision,
                recipient, "system:inventory-service");
    }

    /** A1. */
    @Test
    void ignoresADisposal() {
        service.decided(lot(Decision.DISPOSE, null));

        verifyNoInteractions(orders, products, pickList, numbers, events);
    }

    /** BR-6, E2: the rules of every recipient. */
    @Test
    void refusesAnUnusableReturnAddressForGood() {
        assertThatThrownBy(() -> service.decided(lot(Decision.RETURN_TO_SELLER, "not an address")))
                .isInstanceOf(NonRetryableEventException.class).hasMessageEndingWith("returnRecipient: email");
        verifyNoInteractions(orders, products, numbers, events);
    }

    /** A2, BR-5. */
    @Test
    void makesNoSecondOrderForALot() {
        when(orders.existsByQuarantineLotId(any())).thenReturn(true);

        service.decided(lot(Decision.RETURN_TO_SELLER, "testy@example.test"));

        verifyNoInteractions(products, pickList, numbers, events);
    }

    /** E1: not a {@link NonRetryableEventException}, so the event is tried again. */
    @Test
    void retriesWhileTheProductIsUnknown() {
        assertThatThrownBy(() -> service.decided(lot(Decision.RETURN_TO_SELLER, "testy@example.test")))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(pickList, numbers, events);
    }
}
