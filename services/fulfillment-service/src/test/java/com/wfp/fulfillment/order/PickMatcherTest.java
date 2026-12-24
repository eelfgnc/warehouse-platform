package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.wfp.fulfillment.common.error.FieldViolation;
import com.wfp.fulfillment.order.dto.ConfirmPickRequest.Entry;
import com.wfp.fulfillment.order.dto.PickAllocation;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** UC-FULFILLMENT-010 BR-1, BR-2, BR-7 and E1. */
class PickMatcherTest {

    private final PickAllocation mugs = allocation("A-01", 3);
    private final PickAllocation phones = allocation("B-01", 2, "IU-1", "IU-2");
    private final PickAllocation tablets = allocation("C-01", 1, "IU-3");
    private final List<PickAllocation> pickList = List.of(mugs, phones, tablets);

    @Test
    void theExactPickListMatchesInAnyOrderAndWithSurroundingBlanks() {
        assertThat(PickMatcher.differences(pickList, List.of(entry(tablets, 1, "IU-3"),
                new Entry(mugs.allocationId(), 3, null),
                entry(phones, 2, "  IU-2\t", "IU-1\r\n")))).isEmpty();
        assertThat(PickMatcher.differences(pickList, List.of(entry(mugs, 3),
                entry(phones, 2, "IU-1", "IU-2"), entry(tablets, 1, "IU-3")))).isEmpty();
    }

    /** BR-7: the case counts. */
    @Test
    void aBarcodeInAnotherCaseDoesNotMatch() {
        assertThat(differences(entry(mugs, 3), entry(phones, 2, "iu-1", "IU-2"), entry(tablets, 1, "IU-3")))
                .containsExactly(tuple("allocations[1].barcodes[0]", "UNEXPECTED_BARCODE"),
                        tuple("allocations[1].barcodes", "MISSING_BARCODE"));
    }

    @Test
    void aBarcodeOfAnotherAllocationIsNamedAsSuch() {
        assertThat(differences(entry(mugs, 3), entry(phones, 2, "IU-1", "IU-3"), entry(tablets, 1, "IU-2")))
                .containsExactly(tuple("allocations[1].barcodes[1]", "BARCODE_OF_OTHER_ALLOCATION"),
                        tuple("allocations[1].barcodes", "MISSING_BARCODE"),
                        tuple("allocations[2].barcodes[0]", "BARCODE_OF_OTHER_ALLOCATION"),
                        tuple("allocations[2].barcodes", "MISSING_BARCODE"));
    }

    @Test
    void barcodesMustBeThereOnceAndOnlyForSerializedProducts() {
        assertThat(differences(entry(mugs, 3, "IU-9"), entry(phones, 2, "IU-1", " IU-1", "IU-2"),
                new Entry(tablets.allocationId(), 1, null)))
                .containsExactly(tuple("allocations[0].barcodes", "BARCODES_NOT_ALLOWED"),
                        tuple("allocations[1].barcodes[1]", "DUPLICATE_BARCODE"),
                        tuple("allocations[2].barcodes", "MISSING_BARCODE"));
    }

    /** BR-1, BR-2: a quantity spread over two entries of one allocation is not accepted. */
    @Test
    void everyAllocationIsInTheRequestExactlyOnce() {
        assertThat(differences(entry(mugs, 1), entry(mugs, 2), entry(allocation("Z-01", 1), 1),
                entry(phones, 2, "IU-1", "IU-2")))
                .containsExactly(tuple("allocations[0].quantity", "QUANTITY_MISMATCH"),
                        tuple("allocations[1].allocationId", "DUPLICATE_ALLOCATION"),
                        tuple("allocations[2].allocationId", "UNKNOWN_ALLOCATION"),
                        tuple("allocations", "MISSING_ALLOCATION"));
    }

    /** The messages say what differs. */
    @Test
    void theMessagesNameWhatDiffers() {
        assertThat(PickMatcher.differences(List.of(mugs, phones), List.of(entry(mugs, -1))))
                .extracting(FieldViolation::message)
                .containsExactly("expected 3, got -1",
                        "allocation " + phones.allocationId() + " (SKU at B-01) is missing");
        assertThat(PickMatcher.differences(List.of(tablets), List.of(entry(tablets, 1))))
                .extracting(FieldViolation::message).containsExactly("the unit IU-3 was not scanned");
    }

    private List<org.assertj.core.groups.Tuple> differences(Entry... entries) {
        return PickMatcher.differences(pickList, List.of(entries)).stream()
                .map(e -> tuple(e.field(), e.code())).toList();
    }

    private static Entry entry(PickAllocation allocation, int quantity, String... barcodes) {
        return new Entry(allocation.allocationId(), quantity, List.of(barcodes));
    }

    private static PickAllocation allocation(String location, int quantity, String... barcodes) {
        return new PickAllocation(UUID.randomUUID(), UUID.randomUUID(), "SKU", UUID.randomUUID(), location, quantity,
                List.of(barcodes).stream()
                        .map(barcode -> new PickAllocation.Unit(UUID.randomUUID(), barcode, null)).toList());
    }
}
