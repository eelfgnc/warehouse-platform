package com.wfp.inventory.reservation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** UC-INVENTORY-014 BR-5: one line from as few locations as possible. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class LocationPlan {

    /** A stock item with stock of the product in the chosen warehouse. */
    record Bin(UUID stockItemId, UUID locationId, String locationCode, boolean serialized, int available) {
    }

    record Take(Bin bin, int quantity) {
    }

    /**
     * The smallest location that covers the quantity alone (large ones stay intact); otherwise the largest ones first,
     * ties by location code.
     *
     * @throws IllegalStateException if the locations hold less than the quantity
     */
    static List<Take> plan(List<Bin> bins, int quantity) {
        var single = bins.stream()
                .filter(bin -> bin.available() >= quantity)
                .min(Comparator.comparingInt(Bin::available).thenComparing(Bin::locationCode));
        if (single.isPresent()) {
            return List.of(new Take(single.get(), quantity));
        }
        List<Take> takes = new ArrayList<>();
        int open = quantity;
        for (Bin bin : bins.stream()
                .sorted(Comparator.comparingInt(Bin::available).reversed().thenComparing(Bin::locationCode))
                .toList()) {
            int take = Math.min(open, bin.available());
            if (take > 0) {
                takes.add(new Take(bin, take));
                open -= take;
            }
        }
        if (open > 0) {
            // a location was deactivated between the choice of the warehouse and here: a retry sees it
            throw new IllegalStateException("The stock of the chosen warehouse changed during the reservation");
        }
        return takes;
    }
}
