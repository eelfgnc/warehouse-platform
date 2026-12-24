package com.wfp.inbound.shipment;

import com.wfp.inbound.common.error.ApiException;
import com.wfp.inbound.common.error.FieldViolation;
import com.wfp.inbound.common.security.CurrentUser;
import com.wfp.inbound.common.security.WarehouseScope;
import com.wfp.inbound.readmodel.ReadModels;
import com.wfp.inbound.readmodel.TrackingMode;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What warehouse staff do with submitted shipments (UC-INBOUND-005, 007 and 008). Everything is limited to the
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
        InboundShipment shipment = lockSubmitted(user, shipmentId, request.version(),
                "Staff can cancel a shipment only while it is submitted.");
        shipment.cancelByStaff(request.reasonCode(), request.note(), user.userId(), now());
        shipments.saveAndFlush(shipment);
        events.cancelledByStaff(shipment, user.userId());
        return view(shipment);
    }

    /** UC-INBOUND-008. The endpoint allows workers and managers only. */
    @Transactional
    public StaffShipmentResponse receive(CurrentUser user, UUID shipmentId, ReceiveShipmentRequest request) {
        InboundShipment shipment = lockSubmitted(user, shipmentId, request.version(),
                "Only a submitted shipment can be received.");
        Map<UUID, Integer> quantities = checkQuantities(shipment, request.lines());
        Map<UUID, List<PackageFlag>> flags = checkFlags(shipment, request.packageFlags());
        shipment.receive(quantities, flags, request.packagesReceivedCount(), user.userId(), now());
        shipments.saveAndFlush(shipment);
        events.received(shipment);
        return view(shipment);
    }

    /** Parallel changes wait for the row lock here and then fail on the status or the version. */
    private InboundShipment lockSubmitted(CurrentUser user, UUID shipmentId, long version, String otherwise) {
        InboundShipment shipment = shipments.findForStaffUpdate(shipmentId).filter(s -> visible(user, s))
                .orElseThrow(StaffShipmentService::notFound);
        if (shipment.getStatus() != ShipmentStatus.SUBMITTED) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", otherwise);
        }
        if (shipment.getVersion() != version) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The shipment was changed in the meantime. Reload it and try again.");
        }
        return shipment;
    }

    /** Exactly one quantity per line (BR-2), at most 2,000 for a serialized product (BR-5). */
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
        UUID quarantine = shipment.getQuarantineLocationId();
        return StaffShipmentResponse.from(shipment,
                readModels.warehouseLabel(shipment.getWarehouseId()).orElse(null),
                quarantine == null ? null : readModels.locationCode(quarantine).orElse(null));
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
