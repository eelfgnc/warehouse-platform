package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.inbox.NonRetryableEventException;
import com.wfp.fulfillment.order.ReservationResult.Allocation;
import com.wfp.fulfillment.order.ReservationResult.Failed;
import com.wfp.fulfillment.order.ReservationResult.Reserved;
import com.wfp.fulfillment.order.ReservationResult.Unit;
import com.wfp.fulfillment.order.dto.HoldShortage;
import com.wfp.fulfillment.readmodel.TrackingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Applies the answer of inventory-service to an order (UC-FULFILLMENT-005, 006), in the transaction of the consumer.
 *
 * <p>Only an order that is waiting for the reservation changes. A result for any other status is late and ignored: a
 * cancelled order stays cancelled. The events carry no attempt number; a result of an earlier attempt can only be a
 * redelivery, which the inbox skips, because an order is retried only after that result was applied and inventory
 * answers each attempt once.
 *
 * <p>The update of the order checks its version. A concurrent command therefore rolls this transaction back, inbox row
 * included, and the redelivery sees the new status.
 */
@Service
@RequiredArgsConstructor
@Slf4j
class ReservationResultService {

    private final FulfillmentOrderRepository orders;
    private final PickListRepository pickList;
    private final OrderEvents events;
    private final JsonMapper json;
    private final Clock clock;

    @Transactional(propagation = Propagation.MANDATORY)
    public void reserved(Reserved result) {
        awaiting(result.fulfillmentOrderId(), result.sellerId()).ifPresent(order -> {
            Map<UUID, FulfillmentOrderLine> lines = linesByProduct(order);
            check(order, lines, result.allocations());
            order.readyForPicking(result.warehouseId(), result.reservationId(), result.reservedAt(), now());
            // the versioned update first: nothing else is written for an order that changed in the meantime
            orders.saveAndFlush(order);
            result.allocations().forEach(allocation -> pickList.add(order, lines.get(allocation.productId()).getId(),
                    allocation));
            events.readyForPicking(order, result.allocations());
        });
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void failed(Failed result) {
        awaiting(result.fulfillmentOrderId(), result.sellerId()).ifPresent(order -> {
            Map<UUID, FulfillmentOrderLine> lines = linesByProduct(order);
            List<HoldShortage> shortages = result.shortages().stream().map(shortage -> {
                FulfillmentOrderLine line = lines.get(shortage.productId());
                if (line == null) {
                    throw invalid(order, "a shortage names a product that is not ordered");
                }
                return new HoldShortage(shortage.productId(), line.getSku(), shortage.requested(),
                        shortage.availableTotal(), shortage.reason().name());
            }).toList();
            order.putOnHold(result.reason().name(), json.writeValueAsString(shortages), result.failedAt(), now());
            orders.saveAndFlush(order);
            events.putOnHold(order, shortages);
        });
    }

    /**
     * The order the result is for, or empty if the result is late. An unknown order or a different seller cannot
     * happen, because a result only follows an event of this service.
     */
    private Optional<FulfillmentOrder> awaiting(UUID orderId, UUID sellerId) {
        FulfillmentOrder order = orders.findById(orderId)
                .orElseThrow(() -> new NonRetryableEventException("Order " + orderId + " does not exist"));
        if (!order.getSellerId().equals(sellerId)) {
            throw invalid(order, "the seller is not the order's seller");
        }
        if (order.getStatus() != OrderStatus.AWAITING_RESERVATION) {
            log.info("Ignoring a reservation result for order {} in status {}", orderId, order.getStatus());
            return Optional.empty();
        }
        return Optional.of(order);
    }

    /** UC-FULFILLMENT-005 BR-3. */
    private static void check(FulfillmentOrder order, Map<UUID, FulfillmentOrderLine> lines,
                              List<Allocation> allocations) {
        Set<List<UUID>> places = new HashSet<>();
        Set<UUID> unitIds = new HashSet<>();
        Set<String> barcodes = new HashSet<>();
        for (Allocation allocation : allocations) {
            FulfillmentOrderLine line = lines.get(allocation.productId());
            if (line == null) {
                throw invalid(order, "an allocated product is not ordered");
            }
            if (!places.add(List.of(allocation.productId(), allocation.locationId()))) {
                throw invalid(order, "a product is allocated twice at one location");
            }
            int units = line.getTrackingMode() == TrackingMode.SERIALIZED ? allocation.quantity() : 0;
            if (allocation.units().size() != units) {
                throw invalid(order, "the number of units does not fit the allocation");
            }
            for (Unit unit : allocation.units()) {
                if (!unitIds.add(unit.unitId()) || !barcodes.add(unit.barcode())) {
                    throw invalid(order, "a unit is allocated twice");
                }
            }
        }
        for (FulfillmentOrderLine line : lines.values()) {
            long allocated = allocations.stream().filter(a -> a.productId().equals(line.getProductId()))
                    .mapToLong(Allocation::quantity).sum();
            if (allocated != line.getQuantity()) {
                throw invalid(order, "the allocated quantities do not sum to the line quantity");
            }
        }
    }

    private static Map<UUID, FulfillmentOrderLine> linesByProduct(FulfillmentOrder order) {
        return order.getLines().stream()
                .collect(Collectors.toMap(FulfillmentOrderLine::getProductId, Function.identity()));
    }

    private static NonRetryableEventException invalid(FulfillmentOrder order, String problem) {
        return new NonRetryableEventException("Reservation result for order " + order.getId() + ": " + problem);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
