package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.error.FieldViolation;
import com.wfp.fulfillment.order.dto.ConfirmPickRequest.Entry;
import com.wfp.fulfillment.order.dto.PickAllocation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Compares a pick confirmation with the pick list (UC-FULFILLMENT-010 BR-1, BR-2, BR-7): every allocation exactly once,
 * with exactly its quantity and, for serialized products, exactly its barcodes. All differences are reported at once.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PickMatcher {

    /** Empty if the confirmation equals the pick list. */
    static List<FieldViolation> differences(List<PickAllocation> pickList, List<Entry> entries) {
        Map<UUID, PickAllocation> open = pickList.stream().collect(Collectors.toMap(PickAllocation::allocationId,
                Function.identity(), (a, b) -> a, LinkedHashMap::new));
        Set<String> allocated = pickList.stream().flatMap(a -> a.units().stream()).map(PickAllocation.Unit::barcode)
                .collect(Collectors.toSet());
        Set<UUID> seen = new HashSet<>();
        List<FieldViolation> errors = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            String field = "allocations[" + i + "]";
            if (!seen.add(entry.allocationId())) {
                errors.add(new FieldViolation(field + ".allocationId", "DUPLICATE_ALLOCATION",
                        "the allocation is in the request more than once"));
                continue;
            }
            PickAllocation allocation = open.remove(entry.allocationId());
            if (allocation == null) {
                errors.add(new FieldViolation(field + ".allocationId", "UNKNOWN_ALLOCATION",
                        "is not an allocation of this order"));
                continue;
            }
            if (entry.quantity() != allocation.quantity()) {
                errors.add(new FieldViolation(field + ".quantity", "QUANTITY_MISMATCH",
                        "expected " + allocation.quantity() + ", got " + entry.quantity()));
            }
            compareBarcodes(field + ".barcodes", allocation, entry.barcodes(), allocated, errors);
        }
        open.values().forEach(missing -> errors.add(new FieldViolation("allocations", "MISSING_ALLOCATION",
                "allocation " + missing.allocationId() + " (" + missing.sku() + " at " + missing.locationCode()
                        + ") is missing")));
        return errors;
    }

    private static void compareBarcodes(String field, PickAllocation allocation, List<String> barcodes,
                                        Set<String> allocatedInOrder, List<FieldViolation> errors) {
        List<String> scanned = barcodes == null ? List.of() : barcodes;
        if (allocation.units().isEmpty()) {
            if (!scanned.isEmpty()) {
                errors.add(new FieldViolation(field, "BARCODES_NOT_ALLOWED",
                        "the product is tracked by quantity and takes no barcodes"));
            }
            return;
        }
        Set<String> missing = allocation.units().stream().map(PickAllocation.Unit::barcode)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> seen = new HashSet<>();
        for (int j = 0; j < scanned.size(); j++) {
            String barcode = scanned.get(j).strip();
            String element = field + "[" + j + "]";
            if (!seen.add(barcode)) {
                errors.add(new FieldViolation(element, "DUPLICATE_BARCODE", "the barcode was already scanned"));
            } else if (!missing.remove(barcode)) {
                errors.add(allocatedInOrder.contains(barcode)
                        ? new FieldViolation(element, "BARCODE_OF_OTHER_ALLOCATION",
                                "the unit is allocated to another entry of the pick list")
                        : new FieldViolation(element, "UNEXPECTED_BARCODE", "no unit with this barcode is allocated"));
            }
        }
        missing.forEach(barcode -> errors.add(new FieldViolation(field, "MISSING_BARCODE",
                "the unit " + barcode + " was not scanned")));
    }
}
