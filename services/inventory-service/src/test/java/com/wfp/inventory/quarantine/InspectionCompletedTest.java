package com.wfp.inventory.quarantine;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.inventory.readmodel.TrackingMode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-INVENTORY-012 E2 and validations: what contradicts itself can never be applied. */
class InspectionCompletedTest {

    private static final InspectionCompleted.Rejection DAMAGED =
            new InspectionCompleted.Rejection(RejectionReason.DAMAGED, 1, null);

    @Test
    void aLineWithoutRejectionsNeedsNothingElse() {
        assertThatCode(() -> new InspectionCompleted.Line(UUID.randomUUID(), UUID.randomUUID(), null, null, 0, null,
                null, null)).doesNotThrowAnyException();
    }

    @Test
    void aSerializedLineNeedsOneUnitPerRejectedPiece() {
        assertThatThrownBy(() -> line(TrackingMode.SERIALIZED, 1, List.of(), List.of(DAMAGED), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> line(TrackingMode.QUANTITY, 1,
                List.of(new InspectionCompleted.Unit(UUID.randomUUID(), "IU1", null, null)), List.of(DAMAGED),
                List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theReasonsMustAddUpAndOtherNeedsANote() {
        assertThatThrownBy(() -> line(TrackingMode.QUANTITY, 2, List.of(), List.of(DAMAGED), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new InspectionCompleted.Rejection(RejectionReason.OTHER, 1, " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new InspectionCompleted.Rejection(RejectionReason.DAMAGED, 0, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPhotoIsListedOnce() {
        UUID photo = UUID.randomUUID();
        assertThatThrownBy(() -> line(TrackingMode.QUANTITY, 1, List.of(), List.of(DAMAGED), List.of(photo, photo)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static InspectionCompleted.Line line(TrackingMode mode, int rejected, List<InspectionCompleted.Unit> units,
                                                 List<InspectionCompleted.Rejection> reasons, List<UUID> photos) {
        return new InspectionCompleted.Line(UUID.randomUUID(), UUID.randomUUID(), "SKU", mode, rejected, units,
                reasons, photos);
    }
}
