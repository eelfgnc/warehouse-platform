package com.wfp.inbound.shipment;

import com.wfp.inbound.common.error.ApiException;
import com.wfp.inbound.common.error.dto.ProblemResponse;
import com.wfp.inbound.common.idempotency.IdempotencyService;
import com.wfp.inbound.common.idempotency.RequestHasher;
import com.wfp.inbound.common.security.CurrentUser;
import com.wfp.inbound.common.security.CurrentUserProvider;
import com.wfp.inbound.common.validation.NoNul;
import com.wfp.inbound.shipment.dto.InspectShipmentRequest;
import com.wfp.inbound.shipment.dto.PutAwayRequest;
import com.wfp.inbound.shipment.dto.ReceiveShipmentRequest;
import com.wfp.inbound.shipment.dto.StaffCancelShipmentRequest;
import com.wfp.inbound.shipment.dto.StaffShipmentResponse;
import com.wfp.inbound.shipment.dto.StaffShipmentSummaryResponse;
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
import java.time.LocalDate;
import java.util.Arrays;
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

/** The staff view of inbound shipments, always limited to the caller's warehouses (ADR-0017). */
@RestController
@RequestMapping("/api/v1/ops/inbound-shipments")
@Tag(name = "inbound-shipments")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StaffShipmentController {

    private static final String PROBLEM = "application/problem+json";
    private static final String STAFF = "hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER','ADMIN')";
    private static final String CANCELLER = "hasAnyRole('WAREHOUSE_MANAGER','ADMIN')";
    private static final String RECEIVER = "hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER')";

    private final StaffShipmentService service;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "listStaffInboundShipments", summary = "List shipments (staff view)",
            description = "Submitted and later shipments of the caller's warehouses (an admin sees all); a warehouseId "
                    + "outside that scope gives an empty page. q is the start of a shipment number. "
                    + "expectedArrivalFrom is inclusive, expectedArrivalTo exclusive.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "createdAt, expectedArrivalDate or shipmentNumber with asc or desc; repeatable. Default expectedArrivalDate,asc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of shipments", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not warehouse staff (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<StaffShipmentSummaryResponse> list(
            @RequestParam(required = false) List<ShipmentStatus> status,
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) UUID sellerId,
            @RequestParam(required = false) @NoNul String q,
            @RequestParam(required = false) LocalDate expectedArrivalFrom,
            @RequestParam(required = false) LocalDate expectedArrivalTo,
            @RequestParam(defaultValue = "0") @Min(0) @Max(InboundShipmentController.MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // read raw: Spring would split "createdAt,asc" at the comma
        String[] rawSort = http.getParameterValues("sort");
        ShipmentSort sort = ShipmentSort.parse(rawSort == null ? null : Arrays.asList(rawSort),
                "expectedArrivalDate,asc");
        // an empty value ("status=") is no filter
        List<ShipmentStatus> statuses = status == null ? null : status.stream().filter(Objects::nonNull).toList();
        String prefix = q == null || q.isBlank() ? null : q.strip();
        return new PagedModel<>(service.list(currentUser.require(), warehouseId, sellerId, statuses, prefix,
                expectedArrivalFrom, expectedArrivalTo, sort, page, size));
    }

    @GetMapping(value = "/{shipmentId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "getStaffInboundShipment", summary = "One shipment (staff view)")
    @ApiResponse(responseCode = "200", description = "The shipment", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid ID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not warehouse staff (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown, a draft, or in a warehouse outside the caller's scope (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    StaffShipmentResponse get(@PathVariable UUID shipmentId) {
        return service.get(currentUser.require(), shipmentId);
    }

    @PostMapping(value = "/{shipmentId}/cancel", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(CANCELLER)
    @Operation(operationId = "cancelInboundShipmentAsStaff",
            summary = "Cancel a submitted shipment that will not arrive (manager, admin)")
    @ApiResponse(responseCode = "200", description = "The shipment, status CANCELLED", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types or invalid ID (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a manager or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown, a draft, or in a warehouse outside the caller's scope (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "Not submitted (INVALID_STATE_TRANSITION), CONCURRENT_MODIFICATION", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    StaffShipmentResponse cancel(@PathVariable UUID shipmentId, @Valid @RequestBody StaffCancelShipmentRequest request) {
        return service.cancel(currentUser.require(), shipmentId, request);
    }

    @PostMapping(value = "/{shipmentId}/receive", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(RECEIVER)
    @Operation(operationId = "receiveInboundShipment",
            summary = "Record what arrived of a submitted shipment (worker, manager)",
            description = "Every line needs a received quantity; a difference to the expected one is recorded as a discrepancy.")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER, required = true,
            description = "UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "200", description = "The shipment, status RECEIVED",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffShipmentResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid ID, or a missing or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a worker or manager (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown, a draft, or in a warehouse outside the caller's scope (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "Not submitted (INVALID_STATE_TRANSITION), CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, TOO_MANY_UNITS, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> receive(@PathVariable UUID shipmentId,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody ReceiveShipmentRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        if (idempotencyKey == null) {
            throw ApiException.invalidParameter(IdempotencyService.HEADER, "REQUIRED", "is required");
        }
        String hash = hasher.hash("receiveInboundShipment", http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, "receiveInboundShipment", hash,
                () -> ResponseEntity.ok(service.receive(user, shipmentId, request)));
    }

    @PostMapping(value = "/{shipmentId}/inspect", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(RECEIVER)
    @Operation(operationId = "inspectInboundShipment",
            summary = "Record the inspection of a received shipment (worker, manager)",
            description = "Every line needs a result: accepted plus rejected is the received quantity. Serialized "
                    + "units get barcodes, returned in the order of units[]. Status INSPECTED, or COMPLETED if nothing "
                    + "is accepted.")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER, required = true,
            description = "UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "200", description = "The shipment, status INSPECTED or COMPLETED",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffShipmentResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid ID, or a missing or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a worker or manager (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown, a draft, or in a warehouse outside the caller's scope (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "Not received (INVALID_STATE_TRANSITION), CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, INSPECTION_QUANTITY_MISMATCH, REJECTION_NOTE_REQUIRED, INVALID_LOCATION, INVALID_ATTACHMENT, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "503", description = "The photos cannot be checked (SERVICE_UNAVAILABLE)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> inspect(@PathVariable UUID shipmentId,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody InspectShipmentRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        if (idempotencyKey == null) {
            throw ApiException.invalidParameter(IdempotencyService.HEADER, "REQUIRED", "is required");
        }
        String hash = hasher.hash("inspectInboundShipment", http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, "inspectInboundShipment", hash,
                () -> ResponseEntity.ok(service.inspect(user, shipmentId, request)));
    }

    @PostMapping(value = "/{shipmentId}/put-aways", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(RECEIVER)
    @Operation(operationId = "recordInboundPutAway",
            summary = "Record that accepted items were placed in storage (worker, manager)",
            description = "May be partial and repeated. A QUANTITY line is placed by quantity, a SERIALIZED line by unit "
                    + "barcodes. No version is needed. Status COMPLETED once everything accepted is placed.")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER, required = true,
            description = "UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "200", description = "The shipment, status INSPECTED or COMPLETED",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffShipmentResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid ID, or a missing or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a worker or manager (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown, a draft, or in a warehouse outside the caller's scope (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "Not inspected (INVALID_STATE_TRANSITION), CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, INVALID_LOCATION, UNKNOWN_UNIT_BARCODE, PUT_AWAY_EXCEEDS_ACCEPTED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> putAway(@PathVariable UUID shipmentId,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody PutAwayRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        if (idempotencyKey == null) {
            throw ApiException.invalidParameter(IdempotencyService.HEADER, "REQUIRED", "is required");
        }
        String hash = hasher.hash("recordInboundPutAway", http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, "recordInboundPutAway", hash,
                () -> ResponseEntity.ok(service.putAway(user, shipmentId, request)));
    }
}
