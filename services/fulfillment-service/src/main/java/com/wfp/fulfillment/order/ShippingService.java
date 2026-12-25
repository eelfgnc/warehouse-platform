package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.error.ApiException;
import com.wfp.fulfillment.common.error.FieldViolation;
import com.wfp.fulfillment.common.security.CurrentUser;
import com.wfp.fulfillment.common.security.WarehouseScope;
import com.wfp.fulfillment.order.dto.FulfillmentOrderResponse;
import com.wfp.fulfillment.order.dto.PickAllocation;
import com.wfp.fulfillment.order.dto.ShipOrderRequest;
import com.wfp.fulfillment.order.dto.StaffFulfillmentOrderResponse;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Shipping a packed order (UC-FULFILLMENT-012). Scope is checked first, then status, then the version, then the
 * tracking number. The versioned update decides a race of two workers: whoever commits second is rejected.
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
        if (request.trackingNumber() == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "TRACKING_NUMBER_REQUIRED",
                    "A tracking number is required to ship an order.",
                    List.of(new FieldViolation("trackingNumber", "REQUIRED", "is required")));
        }
        order.ship(request.carrier(), request.trackingNumber(), user.userId(),
                clock.instant().truncatedTo(ChronoUnit.MILLIS));
        orders.saveAndFlush(order);
        List<PickAllocation> allocations = pickList.find(orderId);
        events.shipped(order, allocations);
        var shared = FulfillmentOrderResponse.from(order, List.of(), orders.packingAttachmentIds(orderId));
        return StaffFulfillmentOrderResponse.from(shared, order, allocations);
    }
}
