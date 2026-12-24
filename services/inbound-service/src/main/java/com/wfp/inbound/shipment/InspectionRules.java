package com.wfp.inbound.shipment;

import com.wfp.inbound.common.error.ApiException;
import com.wfp.inbound.common.error.FieldViolation;
import com.wfp.inbound.readmodel.TrackingMode;
import com.wfp.inbound.shipment.dto.InspectShipmentRequest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
 * The rules of UC-INBOUND-009 that need no other data than the shipment and the request. The quarantine location and the
 * attachments are checked by the caller, which also has the other data.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class InspectionRules {

    /** attachment-service takes at most this many IDs, and it is asked once per request (TL-12, BR-4). */
    static final int MAX_ATTACHMENTS_PER_REQUEST = 100;

    /** @return the result of every line of the shipment, by line ID */
    static Map<UUID, InspectionResult> check(InboundShipment shipment, List<InspectShipmentRequest.Line> requested) {
        Map<UUID, InboundShipmentLine> lines = shipment.getLines().stream()
                .collect(Collectors.toMap(InboundShipmentLine::getId, Function.identity()));
        checkLineSet(lines, requested);
        checkQuantities(lines, requested);
        checkDetails(lines, requested);
        checkNotes(requested);

        Map<UUID, InspectionResult> results = new LinkedHashMap<>();
        requested.forEach(r -> results.put(r.lineId(), result(lines.get(r.lineId()), r)));
        return results;
    }

    /** Every distinct attachment ID of the request. */
    static Set<UUID> attachmentIds(List<InspectShipmentRequest.Line> requested) {
        Set<UUID> ids = requested.stream().flatMap(l -> l.attachmentIds().stream())
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        if (ids.size() > MAX_ATTACHMENTS_PER_REQUEST) {
            throw invalid("VALIDATION_FAILED", "The request is invalid.", List.of(new FieldViolation("lines",
                    "TOO_MANY_ATTACHMENTS", "An inspection can have at most 100 different photos.")));
        }
        return ids;
    }

    private static void checkLineSet(Map<UUID, InboundShipmentLine> lines,
                                     List<InspectShipmentRequest.Line> requested) {
        List<FieldViolation> errors = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < requested.size(); i++) {
            UUID lineId = requested.get(i).lineId();
            String field = "lines[" + i + "].lineId";
            if (!lines.containsKey(lineId)) {
                errors.add(new FieldViolation(field, "UNKNOWN_LINE", "The shipment has no such line."));
            } else if (!seen.add(lineId)) {
                errors.add(new FieldViolation(field, "DUPLICATE_LINE", "Each line can be listed only once."));
            }
        }
        if (errors.isEmpty() && seen.size() < lines.size()) {
            errors.add(new FieldViolation("lines", "MISSING_LINE", "Every line of the shipment needs a result."));
        }
        rejectIfAny("VALIDATION_FAILED", "The request is invalid.", errors);
    }

    /** BR-1: every received unit is inspected. */
    private static void checkQuantities(Map<UUID, InboundShipmentLine> lines,
                                        List<InspectShipmentRequest.Line> requested) {
        String message = "Accepted and rejected must add up to the received quantity.";
        List<FieldViolation> errors = new ArrayList<>();
        for (int i = 0; i < requested.size(); i++) {
            InspectShipmentRequest.Line line = requested.get(i);
            if (line.acceptedQuantity() + line.rejectedQuantity() != lines.get(line.lineId()).getReceivedQuantity()) {
                errors.add(new FieldViolation("lines[" + i + "].acceptedQuantity", "INSPECTION_QUANTITY_MISMATCH",
                        message));
            }
        }
        rejectIfAny("INSPECTION_QUANTITY_MISMATCH", message, errors);
    }

    /** Reasons, units and attachment lists (E8, E13, E15). */
    private static void checkDetails(Map<UUID, InboundShipmentLine> lines,
                                     List<InspectShipmentRequest.Line> requested) {
        List<FieldViolation> errors = new ArrayList<>();
        for (int i = 0; i < requested.size(); i++) {
            InspectShipmentRequest.Line line = requested.get(i);
            String field = "lines[" + i + "].";
            checkReasons(line, field, errors);
            if (new HashSet<>(line.attachmentIds()).size() < line.attachmentIds().size()) {
                errors.add(new FieldViolation(field + "attachmentIds", "DUPLICATE_ATTACHMENT",
                        "Each photo can be listed only once per line."));
            }
            if (lines.get(line.lineId()).getTrackingMode() == TrackingMode.SERIALIZED) {
                checkUnits(line, field, errors);
            } else if (line.units() != null && !line.units().isEmpty()) {
                errors.add(new FieldViolation(field + "units", "UNITS_NOT_ALLOWED",
                        "Only serialized products have units."));
            }
        }
        rejectIfAny("VALIDATION_FAILED", "The request is invalid.", errors);
    }

    private static void checkReasons(InspectShipmentRequest.Line line, String field, List<FieldViolation> errors) {
        Set<RejectionReason> codes = new HashSet<>();
        long sum = 0;
        for (int i = 0; i < line.rejections().size(); i++) {
            InspectShipmentRequest.Rejection rejection = line.rejections().get(i);
            sum += rejection.quantity();
            if (!codes.add(rejection.reasonCode())) {
                errors.add(new FieldViolation(field + "rejections[" + i + "].reasonCode", "DUPLICATE_REASON",
                        "Each reason can be listed only once per line."));
            }
        }
        if (sum != line.rejectedQuantity()) {
            errors.add(new FieldViolation(field + "rejections", "REASON_QUANTITY_MISMATCH",
                    "The quantities of the reasons must add up to the rejected quantity."));
        }
    }

    private static void checkUnits(InspectShipmentRequest.Line line, String field, List<FieldViolation> errors) {
        List<InspectShipmentRequest.Unit> units = line.units();
        if (units == null) {
            return;
        }
        long accepted = units.stream().filter(u -> u.outcome() == UnitOutcome.ACCEPTED).count();
        if (units.size() != line.acceptedQuantity() + line.rejectedQuantity()
                || accepted != line.acceptedQuantity()) {
            errors.add(new FieldViolation(field + "units", "UNIT_COUNT_MISMATCH",
                    "There must be one unit per received unit, with the outcomes of the quantities."));
        }
        Map<RejectionReason, Integer> left = new EnumMap<>(RejectionReason.class);
        line.rejections().forEach(r -> left.merge(r.reasonCode(), r.quantity(), Integer::sum));
        Set<String> serials = new HashSet<>();
        for (int i = 0; i < units.size(); i++) {
            InspectShipmentRequest.Unit unit = units.get(i);
            String path = field + "units[" + i + "].";
            if (unit.manufacturerSerial() != null && !serials.add(unit.manufacturerSerial())) {
                errors.add(new FieldViolation(path + "manufacturerSerial", "DUPLICATE_SERIAL",
                        "A serial number can be used only once per line."));
            }
            RejectionReason code = unit.reasonCode();
            if (code == null) {
                continue;
            }
            if (unit.outcome() == UnitOutcome.ACCEPTED) {
                errors.add(new FieldViolation(path + "reasonCode", "REASON_NOT_ALLOWED",
                        "Only a rejected unit has a reason."));
            } else if (!left.containsKey(code)) {
                errors.add(new FieldViolation(path + "reasonCode", "REASON_NOT_ON_LINE",
                        "The reason is not one of the line's rejections."));
            } else if (left.merge(code, -1, Integer::sum) < 0) {
                errors.add(new FieldViolation(path + "reasonCode", "REASON_QUANTITY_EXCEEDED",
                        "More units have this reason than the line rejects for it."));
            }
        }
    }

    private static void checkNotes(List<InspectShipmentRequest.Line> requested) {
        String message = "The reason OTHER needs a note.";
        List<FieldViolation> errors = new ArrayList<>();
        for (int i = 0; i < requested.size(); i++) {
            List<InspectShipmentRequest.Rejection> rejections = requested.get(i).rejections();
            for (int j = 0; j < rejections.size(); j++) {
                if (rejections.get(j).reasonCode() == RejectionReason.OTHER && rejections.get(j).note() == null) {
                    errors.add(new FieldViolation("lines[" + i + "].rejections[" + j + "].note",
                            "REJECTION_NOTE_REQUIRED", message));
                }
            }
        }
        rejectIfAny("REJECTION_NOTE_REQUIRED", message, errors);
    }

    /** A4: without units in the request, the accepted ones come first. */
    private static InspectionResult result(InboundShipmentLine line, InspectShipmentRequest.Line requested) {
        List<InspectionResult.Unit> units = List.of();
        if (line.getTrackingMode() == TrackingMode.SERIALIZED) {
            if (requested.units() != null) {
                units = requested.units().stream()
                        .map(u -> new InspectionResult.Unit(u.outcome(), u.manufacturerSerial(), u.reasonCode()))
                        .toList();
            } else {
                units = new ArrayList<>(Collections.nCopies(requested.acceptedQuantity(),
                        new InspectionResult.Unit(UnitOutcome.ACCEPTED, null, null)));
                units.addAll(Collections.nCopies(requested.rejectedQuantity(),
                        new InspectionResult.Unit(UnitOutcome.REJECTED, null, null)));
            }
        }
        return new InspectionResult(requested.acceptedQuantity(), requested.rejectedQuantity(),
                requested.rejections().stream()
                        .map(r -> new InspectionResult.Rejection(r.reasonCode(), r.quantity(), r.note())).toList(),
                requested.attachmentIds(), units);
    }

    private static void rejectIfAny(String code, String detail, List<FieldViolation> errors) {
        if (!errors.isEmpty()) {
            throw invalid(code, detail, errors);
        }
    }

    private static ApiException invalid(String code, String detail, List<FieldViolation> errors) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, detail, errors);
    }
}
