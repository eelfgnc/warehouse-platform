package com.wfp.inventory.reservation;

import com.wfp.inventory.reservation.OrderPicked.Picked;
import com.wfp.inventory.reservation.ReservationRepository.AllocatedItem;
import com.wfp.inventory.reservation.ReservationRepository.AllocatedUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * UC-INVENTORY-016: {@code picked[]} must equal the allocations of the reservation. A reservation has at most one
 * allocation per product and location, so that pair names it.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PickCheck {

    private record Place(UUID productId, UUID locationId) {
    }

    static boolean matches(List<AllocatedItem> allocations, List<AllocatedUnit> units, List<Picked> picked) {
        if (allocations.size() != picked.size()) {
            return false;
        }
        Map<UUID, Set<UUID>> allocatedUnits = units.stream().collect(Collectors.groupingBy(
                AllocatedUnit::allocationId, Collectors.mapping(AllocatedUnit::unitId, Collectors.toSet())));
        Map<Place, AllocatedItem> open = new HashMap<>();
        allocations.forEach(item -> open.put(new Place(item.productId(), item.locationId()), item));
        for (Picked entry : picked) {
            AllocatedItem item = open.remove(new Place(entry.productId(), entry.locationId()));
            if (item == null || item.quantity() != entry.quantity()) {
                return false;
            }
            Set<UUID> expected = allocatedUnits.getOrDefault(item.allocationId(), Set.of());
            Set<UUID> actual = new HashSet<>(entry.unitIds());
            if (actual.size() != entry.unitIds().size() || !actual.equals(expected)
                    || (item.serialized() && expected.size() != item.quantity())) {
                return false;
            }
        }
        return true;
    }
}
