package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.error.dto.ProblemResponse;
import com.wfp.fulfillment.common.idempotency.IdempotencyService;
import com.wfp.fulfillment.common.idempotency.RequestHasher;
import com.wfp.fulfillment.common.security.CurrentUser;
import com.wfp.fulfillment.common.security.CurrentUserProvider;
import com.wfp.fulfillment.order.dto.StaffCancelOrderRequest;
import com.wfp.fulfillment.order.dto.StaffFulfillmentOrderResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** The staff view of fulfillment orders, limited to the caller's warehouses (ADR-0017). */
@RestController
@RequestMapping("/api/v1/ops/fulfillment-orders")
@Tag(name = "fulfillment-orders")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StaffOrderController {

    private static final String PROBLEM = "application/problem+json";
    private static final String CANCEL = "cancelFulfillmentOrderAsStaff";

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
}
