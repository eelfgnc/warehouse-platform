package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.error.ApiException;
import com.wfp.fulfillment.common.error.FieldViolation;
import com.wfp.fulfillment.common.security.CurrentUser;
import com.wfp.fulfillment.common.security.WarehouseScope;
import com.wfp.fulfillment.order.dto.ConfirmPickRequest;
import com.wfp.fulfillment.order.dto.FulfillmentOrderResponse;
import com.wfp.fulfillment.order.dto.PickAllocation;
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
 * Confirming the pick of an order (UC-FULFILLMENT-010). Scope is checked first, then status, then the version, then the
 * pick list. The versioned update decides a race with another confirmation, a cancellation or a started picking task:
 * whoever commits second is rejected.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class PickConfirmationService {

    private final FulfillmentOrderRepository orders;
    private final PickListRepository pickList;
    private final OrderEvents events;
    private final Clock clock;

    @Transactional
    public StaffFulfillmentOrderResponse confirm(CurrentUser user, UUID orderId, ConfirmPickRequest request) {
        // BR-4: only the warehouses of the token count, also for a worker who has the ADMIN role too
        WarehouseScope own = WarehouseScope.of(user.warehouseIds());
        FulfillmentOrder order = orders.findById(orderId)
                .filter(o -> o.getWarehouseId() != null && own.canAccess(o.getWarehouseId()))
                .orElseThrow(() -> ApiException.notFound("The fulfillment order does not exist."));
        if (!order.pickable()) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION",
                    "Only an order that is ready for picking or being picked can be picked.");
        }
        FulfillmentOrderService.requireVersion(order, request.version());
        List<PickAllocation> allocations = pickList.find(orderId);
        List<FieldViolation> differences = PickMatcher.differences(allocations, request.allocations());
        if (!differences.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "PICK_MISMATCH",
                    "The picked goods do not match the pick list.", differences);
        }
        order.pick(user.userId(), clock.instant().truncatedTo(ChronoUnit.MILLIS));
        orders.saveAndFlush(order);
        events.picked(order, allocations);
        return StaffFulfillmentOrderResponse.from(FulfillmentOrderResponse.from(order, List.of(), List.of()), order,
                allocations);
    }
}
