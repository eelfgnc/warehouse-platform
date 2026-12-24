package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.error.ApiException;
import com.wfp.fulfillment.common.error.dto.ProblemResponse;
import com.wfp.fulfillment.common.idempotency.IdempotencyService;
import com.wfp.fulfillment.common.idempotency.RequestHasher;
import com.wfp.fulfillment.common.security.CurrentUser;
import com.wfp.fulfillment.common.security.CurrentUserProvider;
import com.wfp.fulfillment.common.validation.NoNul;
import com.wfp.fulfillment.order.dto.CancelOrderRequest;
import com.wfp.fulfillment.order.dto.CreateOrderRequest;
import com.wfp.fulfillment.order.dto.FulfillmentOrderResponse;
import com.wfp.fulfillment.order.dto.FulfillmentOrderSummaryResponse;
import com.wfp.fulfillment.order.dto.RetryReservationRequest;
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
import java.net.URI;
import java.time.Instant;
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

/** The seller view of fulfillment orders. Nothing here may return a warehouse, a location or a staff user. */
@RestController
@RequestMapping("/api/v1/fulfillment-orders")
@Tag(name = "fulfillment-orders")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class FulfillmentOrderController {

    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;
    private static final String PROBLEM = "application/problem+json";
    private static final String READER = "hasAnyRole('SELLER','ADMIN')";
    private static final String CREATE = "createFulfillmentOrder";
    private static final String RETRY = "retryFulfillmentOrderReservation";
    private static final String CANCEL = "cancelFulfillmentOrder";

    private final FulfillmentOrderService service;
    private final OrderCancellationService cancellations;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('SELLER')")
    @Operation(operationId = CREATE, summary = "Create a standard order (seller)")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER, required = true,
            description = "UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "201", description = "Created, status AWAITING_RESERVATION",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = FulfillmentOrderResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, or a missing or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, PRODUCT_NOT_FOUND, PRODUCT_INACTIVE, DUPLICATE_PRODUCT_LINE, INSUFFICIENT_STOCK (errors[] has one entry per short line; code INSUFFICIENT_STOCK, NOT_IN_SINGLE_WAREHOUSE or PRODUCT_INACTIVE), IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "503", description = "The stock cannot be checked; nothing was stored (SERVICE_UNAVAILABLE)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> create(
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        if (idempotencyKey == null) {
            throw ApiException.invalidParameter(IdempotencyService.HEADER, "REQUIRED", "is required");
        }
        String hash = hasher.hash(CREATE, http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.executeAfter(user.userId(), idempotencyKey, CREATE, hash,
                () -> service.check(user, request),
                products -> {
                    FulfillmentOrderResponse created = service.create(user, request, products);
                    return ResponseEntity.created(URI.create("/api/v1/fulfillment-orders/" + created.id()))
                            .body(created);
                });
    }

    @PostMapping(value = "/{orderId}/retry-reservation", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = RETRY, summary = "Try the reservation of an on-hold order again (seller, admin)")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER,
            description = "Optional UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "200", description = "The order, status AWAITING_RESERVATION",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = FulfillmentOrderResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid orderId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's order (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "ORDER_NOT_ON_HOLD, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, PRODUCT_NOT_FOUND, PRODUCT_INACTIVE, INSUFFICIENT_STOCK (errors[] as on create), IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "503", description = "The stock cannot be checked; the order is unchanged (SERVICE_UNAVAILABLE)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> retryReservation(@PathVariable UUID orderId,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody RetryReservationRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        long version = request.version();
        Runnable check = () -> service.checkRetry(service.retryCandidate(user, orderId, version));
        if (idempotencyKey == null) {
            check.run();
            return ResponseEntity.ok(service.retry(user, orderId, version));
        }
        String hash = hasher.hash(RETRY, http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.executeAfter(user.userId(), idempotencyKey, RETRY, hash,
                () -> {
                    check.run();
                    return version;
                },
                checked -> ResponseEntity.ok(service.retry(user, orderId, checked)));
    }

    @PostMapping(value = "/{orderId}/cancel", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('SELLER')")
    @Operation(operationId = CANCEL, summary = "Cancel a standard order before picking has started (seller)")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER,
            description = "Optional UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "200", description = "The order, status CANCELLED",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = FulfillmentOrderResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid orderId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's order (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "CANCELLATION_NOT_ALLOWED, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> cancel(@PathVariable UUID orderId,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CancelOrderRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        String hash = hasher.hash(CANCEL, http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, CANCEL, hash,
                () -> ResponseEntity.ok(cancellations.cancelBySeller(user, orderId, request)));
    }

    @GetMapping(value = "/{orderId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "getFulfillmentOrder", summary = "One order (seller view)")
    @ApiResponse(responseCode = "200", description = "The order", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid ID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's order (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    FulfillmentOrderResponse get(@PathVariable UUID orderId) {
        return service.get(currentUser.require(), orderId);
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "listFulfillmentOrders", summary = "List orders (seller view)",
            description = "A seller sees own orders only (a sellerId parameter is ignored); an admin sees all and may "
                    + "filter by sellerId. q is a whole order number or external order reference. createdFrom is "
                    + "inclusive, createdTo exclusive.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "createdAt,asc or createdAt,desc. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of orders", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<FulfillmentOrderSummaryResponse> list(
            @RequestParam(required = false) List<OrderStatus> status,
            @RequestParam(required = false) OrderType type,
            @RequestParam(required = false) @NoNul String q,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @RequestParam(required = false) String sellerId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // read raw: Spring would split "createdAt,asc" at the comma
        boolean ascending = ascending(http.getParameterValues("sort"));
        // an empty value ("status=") is no filter
        List<OrderStatus> statuses = status == null ? null : status.stream().filter(Objects::nonNull).toList();
        String search = q == null || q.isBlank() ? null : q.strip();
        return new PagedModel<>(service.list(currentUser.require(), sellerId, statuses, type, search, createdFrom,
                createdTo, ascending, page, size));
    }

    /** The only sort field is createdAt (TL-13); of repeated values the first decides. */
    private static boolean ascending(String[] values) {
        boolean result = false;
        for (int i = values == null ? -1 : values.length - 1; i >= 0; i--) {
            result = switch (values[i].replace(" ", "")) {
                case "createdAt", "createdAt,asc" -> true;
                case "createdAt,desc" -> false;
                default -> throw ApiException.invalidParameter("sort", "INVALID_SORT",
                        "must be createdAt,asc or createdAt,desc");
            };
        }
        return result;
    }
}
