package com.wfp.inventory.stock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.inventory.readmodel.TrackingMode;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** UC-INVENTORY-013, validations of the event. */
class PutAwayRecordedTest {

    @Test
    void acceptsAQuantityItemWithoutUnitsAndASerializedItemWithOneUnitPerPiece() {
        assertThat(item(TrackingMode.QUANTITY, 10, null).units()).isEmpty();
        assertThat(item(TrackingMode.SERIALIZED, 2, units(2)).units()).hasSize(2);
    }

    /** UC-INVENTORY-013 validation: quantity > 0; SERIALIZED: equals the number of units. */
    @Test
    void rejectsAQuantityThatIsNotPositiveOrDoesNotMatchTheUnits() {
        assertThatThrownBy(() -> item(TrackingMode.QUANTITY, 0, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> item(TrackingMode.QUANTITY, -1, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> item(TrackingMode.SERIALIZED, 2, units(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> item(TrackingMode.SERIALIZED, 1, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> item(TrackingMode.QUANTITY, 1, units(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsUnitValuesThatDoNotFitTheColumns() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> new PutAwayRecorded.Unit(id, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PutAwayRecorded.Unit(id, " ", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PutAwayRecorded.Unit(id, "X".repeat(21), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PutAwayRecorded.Unit(id, "IU0000000001", "S".repeat(129)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static PutAwayRecorded.Item item(TrackingMode mode, int quantity, List<PutAwayRecorded.Unit> units) {
        return new PutAwayRecorded.Item(UUID.randomUUID(), mode, UUID.randomUUID(), quantity, units);
    }

    private static List<PutAwayRecorded.Unit> units(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> new PutAwayRecorded.Unit(UUID.randomUUID(), "IU000000000" + i, null))
                .toList();
    }
}
