package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.error.ApiException;
import com.wfp.fulfillment.common.security.CurrentUser;
import com.wfp.fulfillment.common.security.Roles;
import com.wfp.fulfillment.order.dto.CancelOrderRequest;
import com.wfp.fulfillment.order.dto.FulfillmentOrderResponse;
import com.wfp.fulfillment.order.dto.StaffCancelOrderRequest;
import com.wfp.fulfillment.order.dto.StaffFulfillmentOrderResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cancelling a standard order (UC-FULFILLMENT-003). Visibility is checked first, then type and status, then the
 * version. The versioned update decides a race: whoever commits second, be it the cancellation, a retry or a
 * reservation result, is rejected.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class OrderCancellationService {

    private final FulfillmentOrderRepository orders;
    private final PickListRepository pickList;
    private final OrderEvents events;
    private final Clock clock;

    /** A seller cancels own orders only, whatever other roles the user has. */
    @Transactional
    public FulfillmentOrderResponse cancelBySeller(CurrentUser user, UUID orderId, CancelOrderRequest request) {
        FulfillmentOrder order = orders.findByIdAndSellerId(orderId, user.requireSellerId())
                .orElseThrow(OrderCancellationService::notFound);
        requireCancellable(order.cancellableBySeller(), "A seller can cancel a standard order only until picking "
                + "has started.");
        FulfillmentOrderService.requireVersion(order, request.version());
        order.cancelBySeller(request.reason(), user.userId(), role(user, Roles.SELLER), now());
        return saveAndPublish(order);
    }

    /** Managers reach the orders of their warehouses, so none without a warehouse; admins reach all. */
    @Transactional
    public StaffFulfillmentOrderResponse cancelByStaff(CurrentUser user, UUID orderId,
                                                       StaffCancelOrderRequest request) {
        FulfillmentOrder order = orders.findById(orderId).filter(o -> visibleToStaff(user, o))
                .orElseThrow(OrderCancellationService::notFound);
        requireCancellable(order.cancellableByStaff(), "Only a standard order that is not picked yet can be "
                + "cancelled.");
        FulfillmentOrderService.requireVersion(order, request.version());
        order.cancelByStaff(request.reasonCode(), request.note(), user.userId(),
                role(user, Roles.WAREHOUSE_MANAGER), now());
        FulfillmentOrderResponse shared = saveAndPublish(order);
        return StaffFulfillmentOrderResponse.from(shared, order, pickList.find(orderId));
    }

    /** The answer has no hold data and no packing photos: a cancelled order was never packed. */
    private FulfillmentOrderResponse saveAndPublish(FulfillmentOrder order) {
        orders.saveAndFlush(order);
        events.cancelled(order);
        return FulfillmentOrderResponse.from(order, List.of(), List.of());
    }

    /** UC-FULFILLMENT-003: ADMIN wins if the caller has several roles. */
    private static String role(CurrentUser user, String otherwise) {
        return user.isAdmin() ? Roles.ADMIN : otherwise;
    }

    private static boolean visibleToStaff(CurrentUser user, FulfillmentOrder order) {
        // the admin check is separate: an order without a warehouse is in nobody's scope
        return user.isAdmin()
                || order.getWarehouseId() != null && user.warehouseScope().canAccess(order.getWarehouseId());
    }

    private static void requireCancellable(boolean cancellable, String message) {
        if (!cancellable) {
            throw ApiException.conflict("CANCELLATION_NOT_ALLOWED", message);
        }
    }

    private static ApiException notFound() {
        return ApiException.notFound("The fulfillment order does not exist.");
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
