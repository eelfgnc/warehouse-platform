package com.wfp.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.tuple;

import com.wfp.inventory.reservation.LocationPlan.Bin;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-INVENTORY-014 BR-5: as few locations as possible. */
class LocationPlanTest {

    /** Criterion 5: a location of 5 and one of 8, an order for 5 takes the 5 only. */
    @Test
    void takesTheSmallestLocationThatCoversTheQuantityAlone() {
        assertThat(plan(5, bin("A", 8), bin("B", 5))).containsExactly(tuple("B", 5));
    }

    @Test
    void equalLocationsAreTakenByCode() {
        assertThat(plan(2, bin("B", 4), bin("A", 4))).containsExactly(tuple("A", 2));
    }

    /** A2: no location alone, so the largest first, ties by code. */
    @Test
    void fillsFromTheLargestLocationsFirst() {
        assertThat(plan(12, bin("A", 2), bin("C", 5), bin("D", 6), bin("B", 5)))
                .containsExactly(tuple("D", 6), tuple("B", 5), tuple("C", 1));
    }

    @Test
    void failsIfTheLocationsHoldLess() {
        assertThatIllegalStateException().isThrownBy(() -> plan(5, bin("A", 4)));
    }

    private static Bin bin(String code, int available) {
        return new Bin(UUID.randomUUID(), UUID.randomUUID(), code, false, available);
    }

    private static List<org.assertj.core.groups.Tuple> plan(int quantity, Bin... bins) {
        return LocationPlan.plan(List.of(bins), quantity).stream()
                .map(take -> tuple(take.bin().locationCode(), take.quantity()))
                .toList();
    }
}
