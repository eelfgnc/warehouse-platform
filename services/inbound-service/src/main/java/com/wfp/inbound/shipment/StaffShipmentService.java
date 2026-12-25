package com.wfp.inbound.shipment;

import com.wfp.inbound.attachment.AttachmentClient;
import com.wfp.inbound.common.error.ApiException;
import com.wfp.inbound.common.error.FieldViolation;
import com.wfp.inbound.common.security.CurrentUser;
import com.wfp.inbound.common.security.WarehouseScope;
import com.wfp.inbound.readmodel.ReadModels;
import com.wfp.inbound.readmodel.TrackingMode;
import com.wfp.inbound.shipment.dto.InspectShipmentRequest;
import com.wfp.inbound.shipment.dto.PutAwayRequest;
import com.wfp.inbound.shipment.dto.ReceiveShipmentRequest;
import com.wfp.inbound.shipment.dto.StaffCancelShipmentRequest;
import com.wfp.inbound.shipment.dto.StaffShipmentResponse;
import com.wfp.inbound.shipment.dto.StaffShipmentSummaryResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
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
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What warehouse staff do with submitted shipments (UC-INBOUND-005 and 007 to 010). Everything is limited to the
 * warehouses of the caller (ADR-0017); a draft, or a shipment of another warehouse, does not exist for them.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class StaffShipmentService {

    /** Java knows far later dates than PostgreSQL can store. */
    private static final int MAX_YEAR = 9999;
    private static final int MAX_SERIALIZED_UNITS = 2_000;

    private final InboundShipmentRepository shipments;
    private final ShipmentQueryRepository queries;
    private final ReadModels readModels;
    private final ShipmentEvents events;
    private final AttachmentClient attachments;
    private final JdbcClient jdbc;
    private final Clock clock;

    @Transactional(readOnly = true)
    public Page<StaffShipmentSummaryResponse> list(CurrentUser user, UUID warehouseId, UUID sellerId,
                                                   List<ShipmentStatus> statuses, String numberPrefix,
                                                   LocalDate arrivalFrom, LocalDate arrivalTo, ShipmentSort sort,
                                                   int page, int size) {
        checkStorable("expectedArrivalFrom", arrivalFrom);
        checkStorable("expectedArrivalTo", arrivalTo);
        WarehouseScope scope = user.warehouseScope();
        Set<UUID> warehouses = warehouseId != null ? scope.intersect(Set.of(warehouseId))
                : scope.isUnrestricted() ? null : scope.warehouseIds();
        var filter = new ShipmentQueryRepository.StaffFilter(warehouses, sellerId, statuses, numberPrefix, arrivalFrom,
                arrivalTo);
        return queries.search(filter, sort, page, size);
    }

    @Transactional(readOnly = true)
    public StaffShipmentResponse get(CurrentUser user, UUID shipmentId) {
        return view(shipments.findById(shipmentId).filter(s -> visible(user, s))
                .orElseThrow(StaffShipmentService::notFound));
    }

    /** UC-INBOUND-005. The endpoint allows managers and admins only. */
    @Transactional
    public StaffShipmentResponse cancel(CurrentUser user, UUID shipmentId, StaffCancelShipmentRequest request) {
        InboundShipment shipment = lock(user, shipmentId, request.version(), ShipmentStatus.SUBMITTED,
                "Staff can cancel a shipment only while it is submitted.");
        shipment.cancelByStaff(request.reasonCode(), request.note(), user.userId(), now());
        shipments.saveAndFlush(shipment);
        events.cancelledByStaff(shipment, user.userId());
        return view(shipment);
    }

    /** UC-INBOUND-008. The endpoint allows workers and managers only. */
    @Transactional
    public StaffShipmentResponse receive(CurrentUser user, UUID shipmentId, ReceiveShipmentRequest request) {
        InboundShipment shipment = lock(user, shipmentId, request.version(), ShipmentStatus.SUBMITTED,
                "Only a submitted shipment can be received.");
        Map<UUID, Integer> quantities = checkQuantities(shipment, request.lines());
        Map<UUID, List<PackageFlag>> flags = checkFlags(shipment, request.packageFlags());
        shipment.receive(quantities, flags, request.packagesReceivedCount(), user.userId(), now());
        shipments.saveAndFlush(shipment);
        events.received(shipment);
        return view(shipment);
    }

    /** UC-INBOUND-009. The endpoint allows workers and managers only. */
    @Transactional
    public StaffShipmentResponse inspect(CurrentUser user, UUID shipmentId, InspectShipmentRequest request) {
        InboundShipment shipment = lock(user, shipmentId, request.version(), ShipmentStatus.RECEIVED,
                "Only a received shipment can be inspected.");
        Map<UUID, InspectionResult> results = InspectionRules.check(shipment, request.lines());
        UUID quarantine = checkQuarantine(shipment, request);
        checkAttachments(shipment, request.lines());

        int units = results.values().stream().mapToInt(r -> r.units().size()).sum();
        shipment.inspect(results, barcodes(units).iterator(), quarantine, user.userId(), now());
        // not save(): the shipment is managed, and merging the new children would look each of them up first
        shipments.flush();
        events.inspected(shipment);
        if (shipment.getStatus() == ShipmentStatus.COMPLETED) {
            events.completedAtInspection(shipment);
        }
        return view(shipment);
    }

    /**
     * UC-INBOUND-010. The endpoint allows workers and managers only. The row lock makes parallel put aways wait for
     * each other, so the version is optional (BR-5).
     */
    @Transactional
    public StaffShipmentResponse putAway(CurrentUser user, UUID shipmentId, PutAwayRequest request) {
        InboundShipment shipment = lock(user, shipmentId, request.version(), ShipmentStatus.INSPECTED,
                "Only an inspected shipment can be put away.");
        Set<UUID> storage = readModels.storageLocations(
                request.items().stream().map(PutAwayRequest.Item::locationId).collect(Collectors.toSet()),
                shipment.getWarehouseId());
        List<PutAwayPlacement> placements = PutAwayRules.check(shipment, request.items(), storage);
        InboundPutAway putAway = shipment.putAway(placements, user.userId(), now());
        shipments.flush();
        events.putAwayRecorded(shipment, putAway, placements);
        if (shipment.getStatus() == ShipmentStatus.COMPLETED) {
            events.completedByPutAway(shipment);
        }
        return view(shipment);
    }

    /** BR-3. A location is ignored if nothing is rejected (A1). */
    private UUID checkQuarantine(InboundShipment shipment, InspectShipmentRequest request) {
        if (request.lines().stream().allMatch(l -> l.rejectedQuantity() == 0)) {
            return null;
        }
        UUID location = request.quarantineLocationId();
        if (location == null || !readModels.isQuarantineLocation(location, shipment.getWarehouseId())) {
            String message = "Rejected items need an active quarantine location of the shipment's warehouse.";
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_LOCATION", message,
                    List.of(new FieldViolation("quarantineLocationId", "INVALID_LOCATION", message)));
        }
        return location;
    }

    /** E11, E12, E15: attachment-service is asked once, and only if there are photos. */
    private void checkAttachments(InboundShipment shipment, List<InspectShipmentRequest.Line> lines) {
        Set<UUID> ids = InspectionRules.attachmentIds(lines);
        if (ids.isEmpty()) {
            return;
        }
        Set<UUID> invalid = attachments.invalidIds(shipment.getSellerId(), ids);
        String message = "The photo does not exist.";
        List<FieldViolation> errors = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            for (int j = 0; j < lines.get(i).attachmentIds().size(); j++) {
                if (invalid.contains(lines.get(i).attachmentIds().get(j))) {
                    errors.add(new FieldViolation("lines[" + i + "].attachmentIds[" + j + "]", "INVALID_ATTACHMENT",
                            message));
                }
            }
        }
        rejectIfAny("INVALID_ATTACHMENT", message, errors);
    }

    /** BR-5: {@code IU} and 10 digits from a global sequence, ascending. */
    private List<String> barcodes(int count) {
        if (count == 0) {
            return List.of();
        }
        return jdbc.sql("SELECT nextval('inbound_unit_barcode_seq') FROM generate_series(1, ?)")
                .param(count).query(Long.class).list().stream().sorted().map("IU%010d"::formatted).toList();
    }

    /**
     * Parallel changes wait for the row lock here and then fail on the status or the version.
     *
     * @param version the version the caller has seen; null if the command does not need one
     */
    private InboundShipment lock(CurrentUser user, UUID shipmentId, Long version, ShipmentStatus required,
                                 String otherwise) {
        InboundShipment shipment = shipments.findForStaffUpdate(shipmentId).filter(s -> visible(user, s))
                .orElseThrow(StaffShipmentService::notFound);
        if (shipment.getStatus() != required) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", otherwise);
        }
        if (version != null && !version.equals(shipment.getVersion())) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The shipment was changed in the meantime. Reload it and try again.");
        }
        return shipment;
    }

    /**
     * Exactly one quantity per line (BR-2); for serialized products at most 2,000 per line and 5,000 in total (BR-5).
     */
    private static Map<UUID, Integer> checkQuantities(InboundShipment shipment,
                                                      List<ReceiveShipmentRequest.Line> received) {
        Map<UUID, InboundShipmentLine> lines = shipment.getLines().stream()
                .collect(Collectors.toMap(InboundShipmentLine::getId, Function.identity()));
        List<FieldViolation> errors = new ArrayList<>();
        Map<UUID, Integer> quantities = new HashMap<>();
        for (int i = 0; i < received.size(); i++) {
            UUID lineId = received.get(i).lineId();
            String field = "lines[" + i + "].lineId";
            if (!lines.containsKey(lineId)) {
                errors.add(new FieldViolation(field, "UNKNOWN_LINE", "The shipment has no such line."));
            } else if (quantities.put(lineId, received.get(i).receivedQuantity()) != null) {
                errors.add(new FieldViolation(field, "DUPLICATE_LINE", "Each line can be listed only once."));
            }
        }
        if (errors.isEmpty() && quantities.size() < lines.size()) {
            errors.add(new FieldViolation("lines", "MISSING_LINE",
                    "Every line of the shipment needs a received quantity."));
        }
        rejectIfAny("VALIDATION_FAILED", "The request is invalid.", errors);

        String tooMany = "A line of a serialized product can hold at most 2,000 units.";
        for (int i = 0; i < received.size(); i++) {
            if (lines.get(received.get(i).lineId()).getTrackingMode() == TrackingMode.SERIALIZED
                    && received.get(i).receivedQuantity() > MAX_SERIALIZED_UNITS) {
                errors.add(new FieldViolation("lines[" + i + "].receivedQuantity", "TOO_MANY_UNITS", tooMany));
            }
        }
        rejectIfAny("TOO_MANY_UNITS", tooMany, errors);
        // only here: inspection and put away accept a shipment that was received before there was this limit
        InboundShipmentService.checkShipmentUnits(quantities.entrySet().stream()
                .filter(e -> lines.get(e.getKey()).getTrackingMode() == TrackingMode.SERIALIZED)
                .mapToLong(Map.Entry::getValue).sum());
        return quantities;
    }

    /** Returns the flags of the flagged packages only. */
    private static Map<UUID, List<PackageFlag>> checkFlags(InboundShipment shipment,
                                                           List<ReceiveShipmentRequest.Package> received) {
        Set<UUID> packages = shipment.getPackages().stream().map(InboundPackage::getId).collect(Collectors.toSet());
        Set<UUID> seen = new HashSet<>();
        List<FieldViolation> errors = new ArrayList<>();
        Map<UUID, List<PackageFlag>> flags = new HashMap<>();
        for (int i = 0; i < received.size(); i++) {
            ReceiveShipmentRequest.Package entry = received.get(i);
            String field = "packageFlags[" + i + "].";
            if (!packages.contains(entry.packageId())) {
                errors.add(new FieldViolation(field + "packageId", "UNKNOWN_PACKAGE",
                        "The shipment has no such package."));
            } else if (!seen.add(entry.packageId())) {
                errors.add(new FieldViolation(field + "packageId", "DUPLICATE_PACKAGE",
                        "Each package can be listed only once."));
            }
            if (Set.copyOf(entry.flags()).size() < entry.flags().size()) {
                errors.add(new FieldViolation(field + "flags", "DUPLICATE_FLAG", "Each flag can be set only once."));
            }
            if (!entry.flags().isEmpty()) {
                flags.put(entry.packageId(), entry.flags());
            }
        }
        rejectIfAny("VALIDATION_FAILED", "The request is invalid.", errors);
        return flags;
    }

    private static void rejectIfAny(String code, String detail, List<FieldViolation> errors) {
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, detail, errors);
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static boolean visible(CurrentUser user, InboundShipment shipment) {
        return shipment.isVisibleToStaff() && user.warehouseScope().canAccess(shipment.getWarehouseId());
    }

    private StaffShipmentResponse view(InboundShipment shipment) {
        Set<UUID> locations = shipment.getPutAways().stream().flatMap(p -> p.getItems().stream())
                .map(InboundPutAwayItem::getLocationId).collect(Collectors.toCollection(HashSet::new));
        if (shipment.getQuarantineLocationId() != null) {
            locations.add(shipment.getQuarantineLocationId());
        }
        return StaffShipmentResponse.from(shipment,
                readModels.warehouseLabel(shipment.getWarehouseId()).orElse(null),
                readModels.locationCodes(locations));
    }

    private static void checkStorable(String parameter, LocalDate date) {
        if (date != null && (date.getYear() < 1 || date.getYear() > MAX_YEAR)) {
            throw ApiException.invalidParameter(parameter, "INVALID_FORMAT", "must be between the years 1 and 9999");
        }
    }

    private static ApiException notFound() {
        return ApiException.notFound("The inbound shipment does not exist.");
    }
}
