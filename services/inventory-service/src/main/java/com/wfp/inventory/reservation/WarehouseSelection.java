package com.wfp.inventory.reservation;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** UC-INVENTORY-014 BR-4: which of the warehouses that can ship the whole order gets it. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class WarehouseSelection {

    /** @param available reservable stock of the ordered products, summed over the lines */
    record Candidate(UUID warehouseId, String code, String country, long available) {
    }

    /** Recipient country first, then the most available stock, then the lowest warehouse code. */
    static Candidate choose(List<Candidate> candidates, String recipientCountry) {
        return candidates.stream()
                .min(Comparator.<Candidate, Boolean>comparing(c -> !c.country().equals(recipientCountry))
                        .thenComparing(Candidate::available, Comparator.reverseOrder())
                        .thenComparing(Candidate::code))
                .orElseThrow();
    }
}
