package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.error.ApiException;
import com.wfp.fulfillment.common.error.dto.ProblemResponse;
import com.wfp.fulfillment.common.idempotency.IdempotencyService;
import com.wfp.fulfillment.common.idempotency.RequestHasher;
import com.wfp.fulfillment.common.security.CurrentUser;
import com.wfp.fulfillment.common.security.CurrentUserProvider;
import com.wfp.fulfillment.common.validation.NoNul;
import com.wfp.fulfillment.order.dto.ConfirmPickRequest;
import com.wfp.fulfillment.order.dto.CorrectTrackingRequest;
import com.wfp.fulfillment.order.dto.PackOrderRequest;
import com.wfp.fulfillment.order.dto.ShipOrderRequest;
import com.wfp.fulfillment.order.dto.StaffCancelOrderRequest;
import com.wfp.fulfillment.order.dto.StaffFulfillmentOrderResponse;
import com.wfp.fulfillment.order.dto.StaffFulfillmentOrderSummaryResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** The staff view of fulfillment orders, limited to the caller's warehouses (ADR-0017). */
@RestController
@RequestMapping("/api/v1/ops/fulfillment-orders")
@Tag(name = "fulfillment-orders")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StaffOrderController {

    private static final String PROBLEM = "application/problem+json";
    private static final String STAFF = "hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER','ADMIN')";
    private static final String CANCEL = "cancelFulfillmentOrderAsStaff";
    private static final String PICK = "confirmFulfillmentOrderPick";
    private static final String PACK = "packFulfillmentOrder";
    private static final String SHIP = "shipFulfillmentOrder";
    private static final String CORRECT_TRACKING = "correctFulfillmentOrderTracking";

    private final FulfillmentOrderService orders;
    private final PickConfirmationService picks;
    private final PackingService packing;
    private final ShippingService shipping;
    private final OrderCancellationService cancellations;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    @PostMapping(value = "/{orderId}/cancel", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('WAREHOUSE_MANAGER','ADMIN')")
    @Operation(operationId = CANCEL, summary = "Cancel a standard order that is not picked yet (manager, admin)")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER,
            description = "Optional UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "200", description = "The order, status CANCELLED",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffFulfillmentOrderResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid orderId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a manager or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown, or (manager) without a warehouse or in one outside the caller's scope (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "CANCELLATION_NOT_ALLOWED, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> cancel(@PathVariable UUID orderId,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody StaffCancelOrderRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        String hash = hasher.hash(CANCEL, http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, CANCEL, hash,
                () -> ResponseEntity.ok(cancellations.cancelByStaff(user, orderId, request)));
    }

    @PostMapping(value = "/{orderId}/pick", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER')")
    @Operation(operationId = PICK, summary = "Confirm the pick of an order (worker, manager)",
            description = "Every allocation of the pick list exactly once, with exactly its quantity and, for "
                    + "serialized products, exactly its barcodes. There are no partial picks and no substitutions.")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER, required = true,
            description = "UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "200", description = "The order, status PICKED",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffFulfillmentOrderResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid orderId, or a missing or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a worker or manager (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown, without a warehouse or in one outside the caller's scope (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED, or PICK_MISMATCH: "
            + "nothing is stored and errors[] lists every difference. Codes and fields: UNKNOWN_ALLOCATION and "
            + "DUPLICATE_ALLOCATION (allocations[i].allocationId), QUANTITY_MISMATCH (allocations[i].quantity), "
            + "BARCODES_NOT_ALLOWED and MISSING_BARCODE (allocations[i].barcodes), UNEXPECTED_BARCODE, "
            + "BARCODE_OF_OTHER_ALLOCATION and DUPLICATE_BARCODE (allocations[i].barcodes[j]), MISSING_ALLOCATION "
            + "(allocations).", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> pick(@PathVariable UUID orderId,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody ConfirmPickRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        if (idempotencyKey == null) {
            throw ApiException.invalidParameter(IdempotencyService.HEADER, "REQUIRED", "is required");
        }
        String hash = hasher.hash(PICK, http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, PICK, hash,
                () -> ResponseEntity.ok(picks.confirm(user, orderId, request)));
    }

    @PostMapping(value = "/{orderId}/pack", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER')")
    @Operation(operationId = PACK, summary = "Record the packing of a picked order (worker, manager)")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER,
            description = "Optional UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "200", description = "The order, status PACKED",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffFulfillmentOrderResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid orderId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a worker or manager (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown, without a warehouse or in one outside the caller's scope (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, TOO_MANY_ATTACHMENTS, INVALID_ATTACHMENT (errors[] lists attachmentIds[i]), IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "503", description = "The photos cannot be checked; the order is unchanged (SERVICE_UNAVAILABLE)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> pack(@PathVariable UUID orderId,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody PackOrderRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        Runnable check = () -> packing.checkPhotos(packing.candidate(user, orderId, request), request.attachmentIds());
        if (idempotencyKey == null) {
            check.run();
            return ResponseEntity.ok(packing.pack(user, orderId, request));
        }
        String hash = hasher.hash(PACK, http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.executeAfter(user.userId(), idempotencyKey, PACK, hash,
                () -> {
                    check.run();
                    return request;
                },
                checked -> ResponseEntity.ok(packing.pack(user, orderId, checked)));
    }

    @PostMapping(value = "/{orderId}/ship", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER')")
    @Operation(operationId = SHIP, summary = "Ship a packed order with carrier and tracking number (worker, manager)",
            description = "Both are free text of at most 100 characters; surrounding blanks are removed. A shipped "
                    + "order cannot be shipped again or cancelled.")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER, required = true,
            description = "UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "200", description = "The order, status SHIPPED",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffFulfillmentOrderResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid orderId, or a missing or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a worker or manager (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown, without a warehouse or in one outside the caller's scope (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, TRACKING_NUMBER_REQUIRED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> ship(@PathVariable UUID orderId,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody ShipOrderRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        if (idempotencyKey == null) {
            throw ApiException.invalidParameter(IdempotencyService.HEADER, "REQUIRED", "is required");
        }
        String hash = hasher.hash(SHIP, http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, SHIP, hash,
                () -> ResponseEntity.ok(shipping.ship(user, orderId, request)));
    }

    @PostMapping(value = "/{orderId}/correct-tracking", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('WAREHOUSE_MANAGER','ADMIN')")
    @Operation(operationId = CORRECT_TRACKING,
            summary = "Correct carrier and tracking number of a shipped order (manager, admin)",
            description = "Standard orders only; the values of a return-to-seller order are final. Both values are "
                    + "required, as for shipping. Values equal to the stored ones change nothing and leave the "
                    + "version as it is. The status, the time of shipping and who shipped stay.")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER,
            description = "Optional UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "200", description = "The order, still SHIPPED",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffFulfillmentOrderResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid orderId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a manager or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown, or (manager) without a warehouse or in one outside the caller's scope (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION (not shipped, or a return-to-seller order), CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, TRACKING_NUMBER_REQUIRED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> correctTracking(@PathVariable UUID orderId,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CorrectTrackingRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        String hash = hasher.hash(CORRECT_TRACKING, http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, CORRECT_TRACKING, hash,
                () -> ResponseEntity.ok(shipping.correctTracking(user, orderId, request)));
    }

    @GetMapping(value = "/{orderId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "getFulfillmentOrderAsStaff", summary = "One order with pick list and parcel (staff view)")
    @ApiResponse(responseCode = "200", description = "The order", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid ID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not warehouse staff or an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown, or (not for admins) without a warehouse or in one outside the caller's scope (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    StaffFulfillmentOrderResponse get(@PathVariable UUID orderId) {
        return orders.getForStaff(currentUser.require(), orderId);
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "listFulfillmentOrdersAsStaff", summary = "List orders (staff view)",
            description = "Workers and managers see the orders of their warehouses; a warehouseId outside them gives "
                    + "an empty page. Admins see all, also orders without a warehouse. q is a whole order number or "
                    + "external order reference.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "createdAt,asc or createdAt,desc. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of orders", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not warehouse staff or an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<StaffFulfillmentOrderSummaryResponse> list(
            @RequestParam(required = false) List<OrderStatus> status,
            @RequestParam(required = false) OrderType type,
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) UUID sellerId,
            @RequestParam(required = false) @NoNul String q,
            @RequestParam(defaultValue = "0") @Min(0) @Max(FulfillmentOrderController.MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // read raw: Spring would split "createdAt,asc" at the comma
        boolean ascending = FulfillmentOrderController.ascending(http.getParameterValues("sort"));
        // an empty value ("status=") is no filter
        List<OrderStatus> statuses = status == null ? null : status.stream().filter(Objects::nonNull).toList();
        String search = q == null || q.isBlank() ? null : q.strip();
        return new PagedModel<>(orders.listForStaff(currentUser.require(), sellerId, warehouseId, statuses, type,
                search, ascending, page, size));
    }
}
