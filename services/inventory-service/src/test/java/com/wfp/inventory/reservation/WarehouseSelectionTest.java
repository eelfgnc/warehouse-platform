package com.wfp.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.inventory.reservation.WarehouseSelection.Candidate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-INVENTORY-014 BR-4 and criterion 2: one test per tie-breaker. */
class WarehouseSelectionTest {

    @Test
    void theRecipientCountryComesBeforeMoreStock() {
        var home = candidate("B", "DE", 10);
        var bigger = candidate("A", "FR", 20);

        assertThat(choose("DE", bigger, home)).isEqualTo(home);
    }

    @Test
    void withinTheCountryTheMostStockWins() {
        var small = candidate("A", "DE", 10);
        var big = candidate("B", "DE", 11);

        assertThat(choose("DE", small, big, candidate("C", "FR", 99))).isEqualTo(big);
    }

    @Test
    void withNoWarehouseInTheCountryTheMostStockWins() {
        var big = candidate("B", "FR", 20);

        assertThat(choose("US", candidate("A", "DE", 10), big)).isEqualTo(big);
    }

    @Test
    void equalStockTakesTheLowestCode() {
        var first = candidate("WH-01", "FR", 20);

        assertThat(choose("US", candidate("WH-02", "DE", 20), first)).isEqualTo(first);
    }

    private static Candidate candidate(String code, String country, long available) {
        return new Candidate(UUID.randomUUID(), code, country, available);
    }

    private static Candidate choose(String country, Candidate... candidates) {
        return WarehouseSelection.choose(List.of(candidates), country);
    }
}
