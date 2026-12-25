package com.wfp.fulfillment.order;

import com.wfp.fulfillment.attachment.AttachmentClient;
import com.wfp.fulfillment.common.error.ApiException;
import com.wfp.fulfillment.common.error.FieldViolation;
import com.wfp.fulfillment.common.security.CurrentUser;
import com.wfp.fulfillment.common.security.WarehouseScope;
import com.wfp.fulfillment.order.dto.FulfillmentOrderResponse;
import com.wfp.fulfillment.order.dto.PackOrderRequest;
import com.wfp.fulfillment.order.dto.PickAllocation;
import com.wfp.fulfillment.order.dto.StaffFulfillmentOrderResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recording the packing of an order (UC-FULFILLMENT-011), in three steps so that no transaction is open while
 * attachment-service is asked: {@link #candidate} checks what can be checked here, {@link #checkPhotos} asks about the
 * photos, {@link #pack} reads the order again and stores. The versioned update decides a race of two workers.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class PackingService {

    /** BR-3 (TL-12). */
    static final int MAX_PHOTOS = 10;

    private final FulfillmentOrderRepository orders;
    private final PickListRepository pickList;
    private final AttachmentClient attachments;
    private final OrderEvents events;
    private final Clock clock;

    /**
     * Scope (E7), status (E4), version (E5) and the photo list (E1, E6), in this order.
     *
     * @return the seller the photos must belong to
     */
    @Transactional(readOnly = true)
    public UUID candidate(CurrentUser user, UUID orderId, PackOrderRequest request) {
        FulfillmentOrder order = find(user, orderId);
        requirePicked(order);
        FulfillmentOrderService.requireVersion(order, request.version());
        requirePhotoList(request.attachmentIds());
        return order.getSellerId();
    }

    /** E2, E3 and A1. Not transactional on purpose: no transaction stays open during the HTTP call. */
    void checkPhotos(UUID sellerId, List<UUID> attachmentIds) {
        if (attachmentIds.isEmpty()) {
            return;
        }
        Set<UUID> invalid = attachments.invalidIds(sellerId, new HashSet<>(attachmentIds));
        if (!invalid.isEmpty()) {
            String message = "The photo does not exist or cannot be used for this order.";
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_ATTACHMENT",
                    "Not all photos can be used for this order.", IntStream.range(0, attachmentIds.size())
                            .filter(i -> invalid.contains(attachmentIds.get(i)))
                            .mapToObj(i -> new FieldViolation(field(i), "INVALID_ATTACHMENT", message))
                            .toList());
        }
    }

    /**
     * The order may have changed while the photos were checked. The version is checked first, so the loser of two
     * parallel requests gets CONCURRENT_MODIFICATION whether it reads before or after the winner's commit.
     */
    @Transactional
    public StaffFulfillmentOrderResponse pack(CurrentUser user, UUID orderId, PackOrderRequest request) {
        FulfillmentOrder order = find(user, orderId);
        FulfillmentOrderService.requireVersion(order, request.version());
        requirePicked(order);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        order.pack(request.weightGrams(), request.lengthMm(), request.widthMm(), request.heightMm(), user.userId(),
                now);
        orders.saveAndFlush(order);
        List<UUID> photos = request.attachmentIds();
        for (int i = 0; i < photos.size(); i++) {
            orders.addPackingAttachment(orderId, photos.get(i), order.getSellerId(), i + 1, now);
        }
        List<PickAllocation> allocations = pickList.find(orderId);
        events.packed(order, allocations, photos);
        return StaffFulfillmentOrderResponse.from(FulfillmentOrderResponse.from(order, List.of(), photos), order,
                allocations);
    }

    /** BR-7: any worker or manager of the warehouse; only the warehouses of the token count, also for an admin. */
    private FulfillmentOrder find(CurrentUser user, UUID orderId) {
        WarehouseScope own = WarehouseScope.of(user.warehouseIds());
        return orders.findById(orderId)
                .filter(o -> o.getWarehouseId() != null && own.canAccess(o.getWarehouseId()))
                .orElseThrow(() -> ApiException.notFound("The fulfillment order does not exist."));
    }

    private static void requirePicked(FulfillmentOrder order) {
        if (order.getStatus() != OrderStatus.PICKED) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "Only a picked order can be packed.");
        }
    }

    private static void requirePhotoList(List<UUID> ids) {
        if (ids.size() > MAX_PHOTOS) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "TOO_MANY_ATTACHMENTS",
                    "An order can have at most " + MAX_PHOTOS + " packing photos.",
                    List.of(new FieldViolation("attachmentIds", "SIZE", "must have at most " + MAX_PHOTOS
                            + " entries")));
        }
        Set<UUID> seen = new HashSet<>();
        List<FieldViolation> repeated = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            if (!seen.add(ids.get(i))) {
                repeated.add(new FieldViolation(field(i), "DUPLICATE", "is listed more than once"));
            }
        }
        if (!repeated.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.",
                    repeated);
        }
    }

    private static String field(int index) {
        return "attachmentIds[" + index + "]";
    }
}
