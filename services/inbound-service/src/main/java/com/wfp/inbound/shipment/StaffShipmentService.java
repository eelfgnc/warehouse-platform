package com.wfp.inbound.shipment;

import com.wfp.inbound.common.error.ApiException;
import com.wfp.inbound.common.security.CurrentUser;
import com.wfp.inbound.common.security.WarehouseScope;
import com.wfp.inbound.readmodel.ReadModels;
import com.wfp.inbound.shipment.dto.StaffCancelShipmentRequest;
import com.wfp.inbound.shipment.dto.StaffShipmentResponse;
import com.wfp.inbound.shipment.dto.StaffShipmentSummaryResponse;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What warehouse staff do with submitted shipments (UC-INBOUND-005 and 007). Everything is limited to the warehouses of
 * the caller (ADR-0017); a draft, or a shipment of another warehouse, does not exist for them.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class StaffShipmentService {

    /** Java knows far later dates than PostgreSQL can store. */
    private static final int MAX_YEAR = 9999;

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
        InboundShipment shipment = shipments.findForStaffUpdate(shipmentId).filter(s -> visible(user, s))
                .orElseThrow(StaffShipmentService::notFound);
        if (shipment.getStatus() != ShipmentStatus.SUBMITTED) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION",
                    "Staff can cancel a shipment only while it is submitted.");
        }
        if (shipment.getVersion() != request.version().longValue()) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The shipment was changed in the meantime. Reload it and try again.");
        }
        shipment.cancelByStaff(request.reasonCode(), request.note(), user.userId(),
                clock.instant().truncatedTo(ChronoUnit.MILLIS));
        shipments.saveAndFlush(shipment);
        events.cancelledByStaff(shipment, user.userId());
        return view(shipment);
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
