package com.wfp.inbound.shipment;

import com.wfp.inbound.common.error.ApiException;
import com.wfp.inbound.common.error.dto.ProblemResponse;
import com.wfp.inbound.common.idempotency.IdempotencyService;
import com.wfp.inbound.common.idempotency.RequestHasher;
import com.wfp.inbound.common.security.CurrentUser;
import com.wfp.inbound.common.security.CurrentUserProvider;
import com.wfp.inbound.common.validation.NoNul;
import com.wfp.inbound.shipment.dto.CancelShipmentRequest;
import com.wfp.inbound.shipment.dto.CreateShipmentRequest;
import com.wfp.inbound.shipment.dto.ShipmentResponse;
import com.wfp.inbound.shipment.dto.ShipmentSummaryResponse;
import com.wfp.inbound.shipment.dto.SubmitShipmentRequest;
import com.wfp.inbound.shipment.dto.UpdateShipmentRequest;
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
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.web.PagedModel;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** The seller view of inbound shipments. Nothing here may return a warehouse, a location or a staff user. */
@RestController
@RequestMapping("/api/v1/inbound-shipments")
@Tag(name = "inbound-shipments")
class InboundShipmentController {

    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    static final int MAX_PAGE = 21_474_836;
    private static final String PROBLEM = "application/problem+json";
    private static final String SELLER = "hasRole('SELLER')";
    private static final String READER = "hasAnyRole('SELLER','ADMIN')";

    private final InboundShipmentService service;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    InboundShipmentController(InboundShipmentService service, CurrentUserProvider currentUser,
                              IdempotencyService idempotency, RequestHasher hasher, JsonMapper json) {
        this.service = service;
        this.currentUser = currentUser;
        this.idempotency = idempotency;
        this.hasher = hasher;
        this.json = json;
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(SELLER)
    @Operation(operationId = "createInboundShipment", summary = "Create a draft (seller)")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER, required = true,
            description = "UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "201", description = "Created, status DRAFT",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ShipmentResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, or a missing or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, PRODUCT_NOT_FOUND, PRODUCT_INACTIVE, DUPLICATE_PRODUCT_LINE, TOO_MANY_UNITS, NO_RECEIVING_WAREHOUSE, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> create(
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateShipmentRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        if (idempotencyKey == null) {
            throw ApiException.invalidParameter(IdempotencyService.HEADER, "REQUIRED", "is required");
        }
        String hash = hasher.hash("createInboundShipment", http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, "createInboundShipment", hash, () -> {
            ShipmentResponse created = service.create(user, request);
            return ResponseEntity.created(URI.create("/api/v1/inbound-shipments/" + created.id())).body(created);
        });
    }

    @PutMapping(value = "/{shipmentId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(SELLER)
    @Operation(operationId = "updateInboundShipment", summary = "Replace the content of a draft (seller)",
            description = "Lines and packages get new IDs. A request without any change returns the shipment as it is.")
    @ApiResponse(responseCode = "200", description = "The saved draft", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types or invalid ID (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's shipment (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "Not a draft (INVALID_STATE_TRANSITION), CONCURRENT_MODIFICATION", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, PRODUCT_NOT_FOUND, PRODUCT_INACTIVE, DUPLICATE_PRODUCT_LINE, TOO_MANY_UNITS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ShipmentResponse update(@PathVariable UUID shipmentId, @Valid @RequestBody UpdateShipmentRequest request) {
        return service.update(currentUser.require(), shipmentId, request);
    }

    @PostMapping(value = "/{shipmentId}/submit", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(SELLER)
    @Operation(operationId = "submitInboundShipment", summary = "Submit a draft (seller)",
            description = "Freezes the content. shipTo can differ from the draft: always show the returned one.")
    @ApiResponse(responseCode = "200", description = "The shipment, status SUBMITTED", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types or invalid ID (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's shipment (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "Not a draft (INVALID_STATE_TRANSITION), CONCURRENT_MODIFICATION", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, EXPECTED_ARRIVAL_DATE_REQUIRED, PRODUCT_NOT_FOUND, PRODUCT_INACTIVE, TOO_MANY_UNITS, NO_RECEIVING_WAREHOUSE", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ShipmentResponse submit(@PathVariable UUID shipmentId, @Valid @RequestBody SubmitShipmentRequest request) {
        return service.submit(currentUser.require(), shipmentId, request.version());
    }

    @PostMapping(value = "/{shipmentId}/cancel", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(SELLER)
    @Operation(operationId = "cancelInboundShipment", summary = "Cancel a draft or submitted shipment (seller)")
    @ApiResponse(responseCode = "200", description = "The shipment, status CANCELLED", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types or invalid ID (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's shipment (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "Already received or cancelled (INVALID_STATE_TRANSITION), CONCURRENT_MODIFICATION", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ShipmentResponse cancel(@PathVariable UUID shipmentId, @Valid @RequestBody CancelShipmentRequest request) {
        return service.cancel(currentUser.require(), shipmentId, request.version(), request.reason());
    }

    @GetMapping(value = "/{shipmentId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "getInboundShipment", summary = "One shipment (seller view)")
    @ApiResponse(responseCode = "200", description = "The shipment", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid ID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's shipment (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ShipmentResponse get(@PathVariable UUID shipmentId) {
        return service.get(currentUser.require(), shipmentId);
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "listInboundShipments", summary = "List shipments (seller view)",
            description = "A seller sees own shipments only (a sellerId parameter is ignored); an admin sees all and may "
                    + "filter by sellerId. q is the start of a shipment number. createdFrom is inclusive, createdTo exclusive.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "createdAt, expectedArrivalDate or shipmentNumber with asc or desc; repeatable. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of shipments", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<ShipmentSummaryResponse> list(
            @RequestParam(required = false) List<ShipmentStatus> status,
            @RequestParam(required = false) @NoNul String q,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @RequestParam(required = false) String sellerId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // read raw: Spring would split "createdAt,asc" at the comma
        String[] rawSort = http.getParameterValues("sort");
        ShipmentSort sort = ShipmentSort.parse(rawSort == null ? null : Arrays.asList(rawSort));
        // an empty value ("status=") is no filter
        List<ShipmentStatus> statuses = status == null ? null : status.stream().filter(Objects::nonNull).toList();
        String prefix = q == null || q.isBlank() ? null : q.strip();
        return new PagedModel<>(service.list(currentUser.require(), sellerId, statuses, prefix, createdFrom, createdTo,
                sort, page, size));
    }
}
