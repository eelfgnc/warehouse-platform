package com.wfp.inventory.reservation;

import com.wfp.inventory.availability.AvailabilityRepository;
import com.wfp.inventory.availability.AvailabilityRepository.WarehouseStock;
import com.wfp.inventory.availability.ShortageRule;
import com.wfp.inventory.availability.ShortageRule.Demand;
import com.wfp.inventory.availability.dto.AvailabilityCheckResponse.Shortage;
import com.wfp.inventory.availability.dto.ShortageReason;
import com.wfp.inventory.common.inbox.NonRetryableEventException;
import com.wfp.inventory.common.util.Ids;
import com.wfp.inventory.reservation.OrderToReserve.Line;
import com.wfp.inventory.reservation.ReservationEvents.Allocation;
import com.wfp.inventory.reservation.ReservationEvents.FailureReason;
import com.wfp.inventory.reservation.ReservationRepository.Product;
import com.wfp.inventory.reservation.ReservationRepository.ProductBin;
import com.wfp.inventory.reservation.WarehouseSelection.Candidate;
import com.wfp.inventory.stock.StockRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * UC-INVENTORY-014: reserves a whole order in one warehouse, or records why that is not possible. No low-stock
 * evaluation yet (issue #136).
 *
 * <p>Lock order (BR-9): the order, then product totals by product ID, then stock items by ID, then units by ID.
 * Everything that decides about stock is read after the product locks, so two orders for the same product never see
 * the same free stock. The order lock is shared with the release, so a cancellation cannot be missed.
 */
@Service
@RequiredArgsConstructor
@Slf4j
class ReservationService {

    private final StockRepository stock;
    private final AvailabilityRepository availability;
    private final ReservationRepository repository;
    private final ReservationEvents events;
    private final JsonMapper json;
    private final Clock clock;

    /** Runs in the transaction of the consumer, so a failure also rolls back the inbox row. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserve(OrderToReserve order, int attemptNo, UUID eventId) {
        if (order.orderType() == OrderToReserve.OrderType.RETURN_TO_SELLER) {
            return; // the goods are in the quarantine lot already (BR-8)
        }
        repository.lockOrder(order.orderId());
        if (repository.cancelled(order.orderId())) { // before E1: a cancelled order needs no product
            log.info("Order {} is cancelled, nothing to reserve", order.orderId()); // A4
            return;
        }
        List<UUID> productIds = order.lines().stream().map(Line::productId).toList();
        Map<UUID, Boolean> active = activeProducts(order, productIds);
        stock.lockProducts(productIds, order.sellerId());
        if (repository.alreadyHandled(order.orderId(), attemptNo)) {
            return;
        }
        List<Demand> demands = order.lines().stream()
                .map(line -> new Demand(line.productId(), line.quantity())).toList();
        List<WarehouseStock> reservable = availability.reservableStock(order.sellerId(), productIds);
        Set<UUID> covering = ShortageRule.coveringWarehouses(demands, reservable);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (covering.isEmpty() || active.containsValue(false)) {
            fail(order, attemptNo, eventId, ShortageRule.shortages(demands, active, reservable), now);
        } else {
            succeed(order, attemptNo, eventId, choose(order, covering, reservable), now);
        }
    }

    /** E1: a product that is not in the read model yet is retried. A foreign product is a broken contract. */
    private Map<UUID, Boolean> activeProducts(OrderToReserve order, List<UUID> productIds) {
        Map<UUID, Product> products = repository.products(productIds).stream()
                .collect(Collectors.toMap(Product::id, product -> product));
        for (UUID id : productIds) {
            Product product = products.get(id);
            if (product == null) {
                throw new IllegalStateException("Product " + id + " is not in the read model");
            }
            if (!product.sellerId().equals(order.sellerId())) {
                throw new NonRetryableEventException(
                        "Product " + id + " does not belong to seller " + order.sellerId());
            }
        }
        return products.values().stream().collect(Collectors.toMap(Product::id, Product::active));
    }

    private UUID choose(OrderToReserve order, Set<UUID> covering, List<WarehouseStock> reservable) {
        List<Candidate> candidates = repository.warehouses(covering).stream()
                .map(warehouse -> new Candidate(warehouse.id(), warehouse.code(), warehouse.country(), reservable
                        .stream().filter(row -> row.warehouseId().equals(warehouse.id()))
                        .mapToLong(WarehouseStock::available).sum()))
                .toList();
        return WarehouseSelection.choose(candidates, order.recipientCountry()).warehouseId();
    }

    private void succeed(OrderToReserve order, int attemptNo, UUID eventId, UUID warehouseId, Instant now) {
        List<ProductBin> bins = repository.lockStockItems(order.sellerId(), warehouseId,
                order.lines().stream().map(Line::productId).toList());
        UUID reservationId = Ids.newId();
        repository.insertReservation(reservationId, order, warehouseId, now);
        List<Allocation> allocations = new ArrayList<>();
        for (Line line : order.lines()) {
            var own = bins.stream().filter(bin -> bin.productId().equals(line.productId()))
                    .map(ProductBin::bin).toList();
            for (var take : LocationPlan.plan(own, line.quantity())) {
                UUID allocationId = repository.allocate(reservationId, order.sellerId(), warehouseId,
                        line.productId(), take.bin(), take.quantity(), now);
                List<ReservationEvents.Unit> units = take.bin().serialized()
                        ? reserveUnits(order, warehouseId, reservationId, allocationId, line, take, now)
                        : List.of();
                allocations.add(new Allocation(line.productId(), line.sku(), take.bin().locationId(),
                        take.bin().locationCode(), take.quantity(), units));
            }
            repository.reserveProductStock(line.productId(), line.quantity());
        }
        repository.insertSucceededAttempt(order, attemptNo, eventId, reservationId, now);
        events.reserved(reservationId, order, warehouseId, allocations, attemptNo, now);
    }

    private List<ReservationEvents.Unit> reserveUnits(OrderToReserve order, UUID warehouseId, UUID reservationId,
                                                      UUID allocationId, Line line, LocationPlan.Take take,
                                                      Instant now) {
        UUID locationId = take.bin().locationId();
        List<ReservationEvents.Unit> units = repository.lockAvailableUnits(locationId, line.productId(),
                take.quantity());
        if (units.size() != take.quantity()) {
            throw new NonRetryableEventException("Product " + line.productId() + " has fewer available units at "
                    + locationId + " than its stock item counts");
        }
        units.forEach(unit -> repository.reserveUnit(unit.unitId(), allocationId, reservationId, order.sellerId(),
                warehouseId, locationId, now));
        return units;
    }

    private void fail(OrderToReserve order, int attemptNo, UUID eventId, List<Shortage> shortages, Instant now) {
        FailureReason reason = shortages.stream().anyMatch(s -> s.reason() == ShortageReason.PRODUCT_INACTIVE)
                ? FailureReason.PRODUCT_INACTIVE : FailureReason.INSUFFICIENT_STOCK;
        repository.insertFailedAttempt(order, attemptNo, eventId, reason, json.writeValueAsString(shortages), now);
        events.failed(order, reason, shortages, attemptNo, now);
    }
}
