package com.wfp.inventory.availability;

import com.wfp.inventory.availability.AvailabilityRepository.WarehouseStock;
import com.wfp.inventory.availability.dto.AvailabilityCheckResponse.Shortage;
import com.wfp.inventory.availability.dto.ShortageReason;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * When a warehouse can ship an order and why none can (TL-32). The pre-check (UC-INVENTORY-011) and the reservation
 * (UC-INVENTORY-014) both decide with this, over the stock of {@link AvailabilityRepository#reservableStock}.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ShortageRule {

    /** One line of an order; each product appears once. */
    public record Demand(UUID productId, int quantity) {
    }

    /** The warehouses whose reservable stock covers every line. */
    public static Set<UUID> coveringWarehouses(List<Demand> demands, List<WarehouseStock> stock) {
        Map<UUID, Map<UUID, Long>> warehouses = new HashMap<>();
        for (WarehouseStock row : stock) {
            warehouses.computeIfAbsent(row.warehouseId(), id -> new HashMap<>()).put(row.productId(), row.available());
        }
        return warehouses.entrySet().stream()
                .filter(warehouse -> demands.stream().allMatch(
                        demand -> warehouse.getValue().getOrDefault(demand.productId(), 0L) >= demand.quantity()))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    /**
     * Inactive products and products short in total come first; only if there are none and still no single warehouse
     * covers every line, all lines are {@code NOT_IN_SINGLE_WAREHOUSE}. Empty exactly if the order can be shipped.
     *
     * @param active whether each demanded product is active
     */
    public static List<Shortage> shortages(List<Demand> demands, Map<UUID, Boolean> active,
                                           List<WarehouseStock> stock) {
        Map<UUID, Long> totals = new HashMap<>();
        stock.forEach(row -> totals.merge(row.productId(), row.available(), Long::sum));
        List<Shortage> shortages = new ArrayList<>();
        for (Demand demand : demands) {
            long total = totals.getOrDefault(demand.productId(), 0L);
            if (!active.get(demand.productId())) {
                shortages.add(shortage(demand, total, ShortageReason.PRODUCT_INACTIVE));
            } else if (total < demand.quantity()) {
                shortages.add(shortage(demand, total, ShortageReason.INSUFFICIENT_STOCK));
            }
        }
        if (shortages.isEmpty() && coveringWarehouses(demands, stock).isEmpty()) {
            demands.forEach(demand -> shortages.add(shortage(demand, totals.getOrDefault(demand.productId(), 0L),
                    ShortageReason.NOT_IN_SINGLE_WAREHOUSE)));
        }
        return shortages;
    }

    private static Shortage shortage(Demand demand, long total, ShortageReason reason) {
        return new Shortage(demand.productId(), demand.quantity(), total, reason);
    }
}
