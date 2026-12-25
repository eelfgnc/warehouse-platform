package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.inbox.NonRetryableEventException;
import com.wfp.fulfillment.order.ReservationResult.Allocation;
import com.wfp.fulfillment.order.dto.Recipient;
import com.wfp.fulfillment.readmodel.ProductSummary;
import com.wfp.fulfillment.readmodel.ProductSummaryStore;
import jakarta.validation.Validator;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the return-to-seller order of a quarantine lot (UC-FULFILLMENT-007), in the transaction of the consumer.
 * The goods are in the lot already, so nothing is reserved and the order is ready for picking at once. There is at
 * most one order per lot (BR-5).
 */
@Service
@RequiredArgsConstructor
@Slf4j
class ReturnOrderService {

    private final FulfillmentOrderRepository orders;
    private final ProductSummaryStore products;
    private final PickListRepository pickList;
    private final OrderNumbers numbers;
    private final OrderEvents events;
    private final Validator validator;
    private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)
    public void decided(QuarantineDisposition lot) {
        if (lot.decision() != QuarantineDisposition.Decision.RETURN_TO_SELLER) {
            return; // inventory and warehouse handle a disposal (A1)
        }
        check(lot);
        // the inbox catches a redelivery; this catches the same lot under another event ID (A2). Events of a lot
        // share one partition, and the unique index on quarantine_lot_id backs this up.
        if (orders.existsByQuarantineLotId(lot.lotId())) {
            log.info("Ignoring the decision for quarantine lot {}: it has a return order already", lot.lotId());
            return;
        }
        // active or not: the goods belong to the seller (BR-7, TL-20). A missing row is retried (E1).
        ProductSummary product = products.findOwn(lot.sellerId(), List.of(lot.productId())).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Product " + lot.productId() + " of quarantine lot " + lot.lotId() + " is not known yet"));

        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        var order = FulfillmentOrder.returnToSeller(numbers.next(OrderType.RETURN_TO_SELLER), lot.sellerId(),
                lot.lotId(), lot.warehouseId(), lot.returnRecipient(), now);
        // SKU and tracking mode are those of the goods in the lot; the read model gives the name only
        order.addLine(new ProductSummary(product.productId(), lot.sku(), product.name(), lot.trackingMode(),
                product.active()), lot.quantity());
        orders.saveAndFlush(order);
        Allocation allocation = lot.allocation();
        pickList.add(order, order.getLines().getFirst().getId(), allocation);
        events.returnCreated(order, List.of(allocation), lot.lotNumber(), lot.decidedByUserId());
    }

    /** The return address meets the rules of every order's recipient (BR-6, E2). Only field names are reported. */
    private void check(QuarantineDisposition lot) {
        var violations = validator.<Recipient>validate(lot.returnRecipient());
        if (!violations.isEmpty()) {
            throw new NonRetryableEventException("Quarantine lot " + lot.lotId() + ": unusable returnRecipient: "
                    + violations.stream().map(v -> v.getPropertyPath().toString()).sorted()
                            .collect(Collectors.joining(", ")));
        }
    }
}
