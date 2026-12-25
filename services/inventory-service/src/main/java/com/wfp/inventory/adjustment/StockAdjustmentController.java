package com.wfp.inventory.adjustment;

import com.wfp.inventory.adjustment.dto.CreateStockAdjustmentRequest;
import com.wfp.inventory.adjustment.dto.StockAdjustmentDetailResponse;
import com.wfp.inventory.adjustment.dto.StockAdjustmentResponse;
import com.wfp.inventory.adjustment.dto.StockAdjustmentResponse;
import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.error.dto.ProblemResponse;
import com.wfp.inventory.common.idempotency.IdempotencyService;
import com.wfp.inventory.common.idempotency.RequestHasher;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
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

/** Stock adjustments by managers (UC-INVENTORY-008) and their staff views (UC-INVENTORY-010). */
@RestController
@RequestMapping("/api/v1/stock-adjustments")
@Tag(name = "stock-adjustments")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockAdjustmentController {

    private static final String PROBLEM = "application/problem+json";
    private static final String READER = "hasAnyRole('WAREHOUSE_MANAGER','ADMIN')";
    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;
    private static final String CREATE = "createStockAdjustment";

    private final StockAdjustmentService service;
    private final StockAdjustmentQueryService queries;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('WAREHOUSE_MANAGER')")
    @Operation(operationId = CREATE, summary = "Correct stock at a location (count correction, lost, found, damaged)")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER, required = true,
            description = "UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "201", description = "The adjustment",
            headers = @Header(name = "Location", schema = @Schema(type = "string")),
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StockAdjustmentDetailResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, or a missing or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a warehouse manager (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown product (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, INVALID_LOCATION, COUNT_CORRECTION_NOT_ALLOWED_FOR_SERIALIZED, DAMAGE_REASON_REQUIRED, REJECTION_NOTE_REQUIRED, QUARANTINE_LOCATION_REQUIRED, INVALID_ATTACHMENT, NEGATIVE_STOCK_NOT_ALLOWED, RESERVED_STOCK_PROTECTED, UNKNOWN_UNIT_BARCODE, UNIT_WAREHOUSE_MISMATCH, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "503", description = "attachment-service cannot be asked about the photos (SERVICE_UNAVAILABLE); nothing is stored", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> create(
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateStockAdjustmentRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        if (idempotencyKey == null) {
            throw ApiException.invalidParameter(IdempotencyService.HEADER, "REQUIRED", "is required");
        }
        String hash = hasher.hash(CREATE, http.getRequestURI(), json.writeValueAsString(request));
        Runnable photos = () -> service.checkAttachments(user, request);
        return idempotency.executeAfter(user.userId(), idempotencyKey, CREATE, hash, photos, () -> {
            var created = service.create(user, request);
            return ResponseEntity.created(URI.create("/api/v1/stock-adjustments/" + created.adjustmentId()))
                    .body(created);
        });
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "listStockAdjustments", summary = "List stock adjustments (staff view)",
            description = "Managers see the adjustments of their warehouses, admins all. A warehouseId outside the "
                    + "scope gives an empty page. createdFrom is inclusive, createdTo exclusive.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "createdAt with asc or desc. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of adjustments", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a manager or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<StockAdjustmentResponse> list(
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID sellerId,
            @RequestParam(required = false) AdjustmentReason reason,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // read raw: Spring would split "createdAt,asc" at the comma
        return new PagedModel<>(queries.list(currentUser.require(), warehouseId, productId, sellerId, reason,
                createdFrom, createdTo, http.getParameterValues("sort"), page, size));
    }

    @GetMapping(value = "/{adjustmentId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "getStockAdjustment", summary = "A stock adjustment with its notes and units (staff view)")
    @ApiResponse(responseCode = "200", description = "The adjustment", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "adjustmentId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a manager or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown adjustment or outside the caller's warehouses (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    StockAdjustmentDetailResponse get(@PathVariable UUID adjustmentId) {
        return queries.get(currentUser.require(), adjustmentId);
    }
}
