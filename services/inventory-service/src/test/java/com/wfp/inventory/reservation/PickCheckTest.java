package com.wfp.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.inventory.reservation.OrderPicked.Picked;
import com.wfp.inventory.reservation.ReservationRepository.AllocatedItem;
import com.wfp.inventory.reservation.ReservationRepository.AllocatedUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-INVENTORY-016 criterion 3: what equals the allocations of a reservation. */
class PickCheckTest {

    private final AllocatedItem quantity = item(3, false);
    private final AllocatedItem serialized = item(2, true);
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final List<AllocatedUnit> units = List.of(
            new AllocatedUnit(serialized.allocationId(), first), new AllocatedUnit(serialized.allocationId(), second));

    @Test
    void theSameGoodsInAnyOrderMatch() {
        assertThat(check(picked(serialized, 2, second, first), picked(quantity, 3))).isTrue();
    }

    @Test
    void anotherQuantityPlaceOrNumberOfEntriesDoesNotMatch() {
        Picked serial = picked(serialized, 2, first, second);
        assertThat(check(serial, picked(quantity, 2))).isFalse();
        assertThat(check(serial)).isFalse();
        assertThat(check(serial, picked(quantity, 3), picked(quantity, 3))).isFalse();
        assertThat(check(serial, serial)).isFalse();
        assertThat(check(serial, new Picked(quantity.productId(), UUID.randomUUID(), 3, List.of()))).isFalse();
    }

    @Test
    void otherMissingExtraOrRepeatedUnitsDoNotMatch() {
        Picked plain = picked(quantity, 3);
        assertThat(check(plain, picked(serialized, 2, first, UUID.randomUUID()))).isFalse();
        assertThat(check(plain, picked(serialized, 2, first))).isFalse();
        assertThat(check(plain, picked(serialized, 2, first, first))).isFalse();
        assertThat(check(plain, picked(serialized, 2, first, second, second))).isFalse();
        assertThat(check(picked(quantity, 3, UUID.randomUUID()), picked(serialized, 2, first, second))).isFalse();
    }

    @Test
    void aSerializedAllocationWithMissingUnitsNeverMatches() {
        assertThat(PickCheck.matches(List.of(serialized), List.of(units.getFirst()),
                List.of(picked(serialized, 2, first)))).isFalse();
    }

    private boolean check(Picked... picked) {
        return PickCheck.matches(List.of(quantity, serialized), units, List.of(picked));
    }

    private static Picked picked(AllocatedItem item, int quantity, UUID... unitIds) {
        return new Picked(item.productId(), item.locationId(), quantity, List.of(unitIds));
    }

    private static AllocatedItem item(int quantity, boolean serialized) {
        return new AllocatedItem(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), quantity,
                serialized);
    }
}
