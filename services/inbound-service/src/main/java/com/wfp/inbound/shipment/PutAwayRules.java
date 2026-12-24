package com.wfp.inbound.shipment;

import com.wfp.inbound.common.error.ApiException;
import com.wfp.inbound.common.error.FieldViolation;
import com.wfp.inbound.readmodel.TrackingMode;
import com.wfp.inbound.shipment.dto.PutAwayRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * Whether a put-away request fits the inspected shipment (UC-INBOUND-010). All items are checked before anything is
 * placed, in this order: the request itself, the locations, the barcodes, the quantities.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PutAwayRules {

    /** @param storageLocations the requested locations that are active STORAGE locations of the shipment's warehouse */
    static List<PutAwayPlacement> check(InboundShipment shipment, List<PutAwayRequest.Item> items,
                                        Set<UUID> storageLocations) {
        Map<UUID, InboundShipmentLine> lines = shipment.getLines().stream()
                .collect(Collectors.toMap(InboundShipmentLine::getId, Function.identity()));
        checkRequest(lines, items);
        checkLocations(items, storageLocations);
        List<PutAwayPlacement> placements = placements(lines, items);
        checkQuantities(placements);
        return placements;
    }

    /** E9 */
    private static void checkRequest(Map<UUID, InboundShipmentLine> lines, List<PutAwayRequest.Item> items) {
        List<FieldViolation> errors = new ArrayList<>();
        Set<List<UUID>> pairs = new HashSet<>();
        Set<String> barcodes = new HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            PutAwayRequest.Item item = items.get(i);
            String field = "items[" + i + "].";
            InboundShipmentLine line = lines.get(item.lineId());
            if (line == null) {
                errors.add(new FieldViolation(field + "lineId", "UNKNOWN_LINE", "The shipment has no such line."));
                continue;
            }
            if (!pairs.add(List.of(item.lineId(), item.locationId()))) {
                errors.add(new FieldViolation(field + "locationId", "DUPLICATE_LOCATION",
                        "List each line and location only once."));
            }
            if (line.getTrackingMode() == TrackingMode.QUANTITY) {
                if (!item.unitBarcodes().isEmpty()) {
                    errors.add(new FieldViolation(field + "unitBarcodes", "NOT_ALLOWED",
                            "Units are only for serialized products."));
                }
                if (item.quantity() == null) {
                    errors.add(new FieldViolation(field + "quantity", "REQUIRED", "is required"));
                }
                continue;
            }
            if (item.unitBarcodes().isEmpty()) {
                errors.add(new FieldViolation(field + "unitBarcodes", "REQUIRED",
                        "Serialized products are put away by unit barcode."));
            } else if (item.quantity() != null && item.quantity() != item.unitBarcodes().size()) {
                errors.add(new FieldViolation(field + "quantity", "MISMATCH",
                        "must be the number of barcodes or left out"));
            }
            for (int j = 0; j < item.unitBarcodes().size(); j++) {
                if (!barcodes.add(item.unitBarcodes().get(j))) {
                    errors.add(new FieldViolation(field + "unitBarcodes[" + j + "]", "DUPLICATE_BARCODE",
                            "Each barcode can be listed only once."));
                }
            }
        }
        rejectIfAny("VALIDATION_FAILED", "The request is invalid.", errors);
    }

    /** E7 */
    private static void checkLocations(List<PutAwayRequest.Item> items, Set<UUID> storageLocations) {
        String message = "Items can be put away only in an active storage location of the shipment's warehouse.";
        List<FieldViolation> errors = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (!storageLocations.contains(items.get(i).locationId())) {
                errors.add(new FieldViolation("items[" + i + "].locationId", "INVALID_LOCATION", message));
            }
        }
        rejectIfAny("INVALID_LOCATION", message, errors);
    }

    /** E8: a barcode names an accepted unit of the item's line that is not placed yet. */
    private static List<PutAwayPlacement> placements(Map<UUID, InboundShipmentLine> lines,
                                                     List<PutAwayRequest.Item> items) {
        String message = "The barcode is not an accepted unit of this line that still has to be put away.";
        Map<UUID, Map<String, InboundUnit>> open = new HashMap<>();
        List<FieldViolation> errors = new ArrayList<>();
        List<PutAwayPlacement> placements = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            PutAwayRequest.Item item = items.get(i);
            InboundShipmentLine line = lines.get(item.lineId());
            if (line.getTrackingMode() == TrackingMode.QUANTITY) {
                placements.add(new PutAwayPlacement(line, item.locationId(), item.quantity(), List.of()));
                continue;
            }
            Map<String, InboundUnit> units = open.computeIfAbsent(line.getId(), id -> line.getUnits().stream()
                    .filter(u -> u.getOutcome() == UnitOutcome.ACCEPTED && u.getPutAwayItemId() == null)
                    .collect(Collectors.toMap(InboundUnit::getBarcode, Function.identity())));
            List<InboundUnit> placed = new ArrayList<>();
            for (int j = 0; j < item.unitBarcodes().size(); j++) {
                InboundUnit unit = units.get(item.unitBarcodes().get(j));
                if (unit == null) {
                    errors.add(new FieldViolation("items[" + i + "].unitBarcodes[" + j + "]", "UNKNOWN_UNIT_BARCODE",
                            message));
                } else {
                    placed.add(unit);
                }
            }
            placements.add(new PutAwayPlacement(line, item.locationId(), placed.size(), placed));
        }
        rejectIfAny("UNKNOWN_UNIT_BARCODE", message, errors);
        return placements;
    }

    /** E6, BR-3: all items of a line together, on top of what earlier put aways placed. */
    private static void checkQuantities(List<PutAwayPlacement> placements) {
        String message = "More would be put away than was accepted.";
        Map<UUID, Long> totals = new HashMap<>();
        List<FieldViolation> errors = new ArrayList<>();
        for (int i = 0; i < placements.size(); i++) {
            InboundShipmentLine line = placements.get(i).line();
            long total = totals.merge(line.getId(), (long) placements.get(i).quantity(), Long::sum);
            if (total > line.getAcceptedQuantity() - line.getPutAwayQuantity()) {
                errors.add(new FieldViolation("items[" + i + "].quantity", "PUT_AWAY_EXCEEDS_ACCEPTED", message));
            }
        }
        rejectIfAny("PUT_AWAY_EXCEEDS_ACCEPTED", message, errors);
    }

    private static void rejectIfAny(String code, String detail, List<FieldViolation> errors) {
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, detail, errors);
        }
    }
}
