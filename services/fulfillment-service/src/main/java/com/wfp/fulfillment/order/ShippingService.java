package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.error.ApiException;
import com.wfp.fulfillment.common.error.FieldViolation;
import com.wfp.fulfillment.common.security.CurrentUser;
import com.wfp.fulfillment.common.security.WarehouseScope;
import com.wfp.fulfillment.order.dto.CorrectTrackingRequest;
import com.wfp.fulfillment.order.dto.FulfillmentOrderResponse;
import com.wfp.fulfillment.order.dto.PickAllocation;
import com.wfp.fulfillment.order.dto.ShipOrderRequest;
import com.wfp.fulfillment.order.dto.StaffFulfillmentOrderResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Shipping a packed order (UC-FULFILLMENT-012) and correcting what was entered then (UC-FULFILLMENT-014). Scope is
 * checked first, then type and status, then the version, then the tracking number. The versioned update decides a race
 * of two writers: whoever commits second is rejected.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ShippingService {

    private final FulfillmentOrderRepository orders;
    private final PickListRepository pickList;
    private final OrderEvents events;
    private final Clock clock;

    @Transactional
    public StaffFulfillmentOrderResponse ship(CurrentUser user, UUID orderId, ShipOrderRequest request) {
        // only the warehouses of the token count, also for a worker who has the ADMIN role too
        WarehouseScope own = WarehouseScope.of(user.warehouseIds());
        FulfillmentOrder order = orders.findById(orderId)
                .filter(o -> o.getWarehouseId() != null && own.canAccess(o.getWarehouseId()))
                .orElseThrow(() -> ApiException.notFound("The fulfillment order does not exist."));
        if (order.getStatus() != OrderStatus.PACKED) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "Only a packed order can be shipped.");
        }
        FulfillmentOrderService.requireVersion(order, request.version());
        requireTrackingNumber(request.trackingNumber());
        order.ship(request.carrier(), request.trackingNumber(), user.userId(), now());
        orders.saveAndFlush(order);
        List<PickAllocation> allocations = pickList.find(orderId);
        events.shipped(order, allocations);
        return view(order, allocations);
    }

    /**
     * Managers reach the orders of their warehouses, admins all. Values equal to the stored ones change nothing, so
     * the version stays and there is no audit entry (BR-6).
     */
    @Transactional
    public StaffFulfillmentOrderResponse correctTracking(CurrentUser user, UUID orderId,
                                                         CorrectTrackingRequest request) {
        FulfillmentOrder order = orders.findById(orderId).filter(o -> o.visibleToStaff(user))
                .orElseThrow(() -> ApiException.notFound("The fulfillment order does not exist."));
        if (!order.trackingCorrectable()) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION",
                    "Carrier and tracking number can be corrected only for a shipped standard order.");
        }
        FulfillmentOrderService.requireVersion(order, request.version());
        requireTrackingNumber(request.trackingNumber());
        String oldCarrier = order.getCarrier();
        String oldTrackingNumber = order.getTrackingNumber();
        if (!request.carrier().equals(oldCarrier) || !request.trackingNumber().equals(oldTrackingNumber)) {
            order.correctTracking(request.carrier(), request.trackingNumber(), user.userId(), now());
            orders.saveAndFlush(order);
            events.trackingCorrected(order, oldCarrier, oldTrackingNumber);
        }
        return view(order, pickList.find(orderId));
    }

    private StaffFulfillmentOrderResponse view(FulfillmentOrder order, List<PickAllocation> allocations) {
        var shared = FulfillmentOrderResponse.from(order, List.of(), orders.packingAttachmentIds(order.getId()));
        return StaffFulfillmentOrderResponse.from(shared, order, allocations);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static void requireTrackingNumber(String trackingNumber) {
        if (trackingNumber == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "TRACKING_NUMBER_REQUIRED",
                    "A tracking number is required for a shipped order.",
                    List.of(new FieldViolation("trackingNumber", "REQUIRED", "is required")));
        }
    }
}
