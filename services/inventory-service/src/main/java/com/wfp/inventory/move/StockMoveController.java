package com.wfp.inventory.move;

import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.error.dto.ProblemResponse;
import com.wfp.inventory.common.idempotency.IdempotencyService;
import com.wfp.inventory.common.idempotency.RequestHasher;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.security.CurrentUserProvider;
import com.wfp.inventory.move.dto.CreateStockMoveRequest;
import com.wfp.inventory.move.dto.StockMoveDetailResponse;
import com.wfp.inventory.move.dto.StockMoveResponse;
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

/** Stock moves between locations of one warehouse, for staff only (UC-INVENTORY-021). */
@RestController
@RequestMapping("/api/v1/stock-moves")
@Tag(name = "stock-moves")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockMoveController {

    private static final String PROBLEM = "application/problem+json";
    private static final String STAFF = "hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER','ADMIN')";
    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;
    private static final String CREATE = "createStockMove";

    private final StockMoveService service;
    private final StockMoveQueryService queries;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = CREATE, summary = "Move unreserved stock to another location of the same warehouse")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER, required = true,
            description = "UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "201", description = "The move",
            headers = @Header(name = "Location", schema = @Schema(type = "string")),
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StockMoveDetailResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, or a missing or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not warehouse staff or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown product (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, INVALID_LOCATION, NEGATIVE_STOCK_NOT_ALLOWED, RESERVED_STOCK_PROTECTED, UNKNOWN_UNIT_BARCODE, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> create(
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateStockMoveRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        if (idempotencyKey == null) {
            throw ApiException.invalidParameter(IdempotencyService.HEADER, "REQUIRED", "is required");
        }
        String hash = hasher.hash(CREATE, http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, CREATE, hash, () -> {
            var created = service.create(user, request);
            return ResponseEntity.created(URI.create("/api/v1/stock-moves/" + created.moveId())).body(created);
        });
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "listStockMoves", summary = "List stock moves (staff view)",
            description = "Workers and managers see the moves of their warehouses, admins all. A warehouseId outside "
                    + "the scope gives an empty page. locationId matches the source or the target. createdFrom is "
                    + "inclusive, createdTo exclusive.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "createdAt with asc or desc. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of moves", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not warehouse staff or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<StockMoveResponse> list(
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) UUID locationId,
            @RequestParam(required = false) Instant createdFrom,
            @RequestParam(required = false) Instant createdTo,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // read raw: Spring would split "createdAt,asc" at the comma
        return new PagedModel<>(queries.list(currentUser.require(), warehouseId, productId, locationId, createdFrom,
                createdTo, http.getParameterValues("sort"), page, size));
    }

    @GetMapping(value = "/{moveId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "getStockMove", summary = "A stock move with its note and units (staff view)")
    @ApiResponse(responseCode = "200", description = "The move", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "moveId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not warehouse staff or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown move or outside the caller's warehouses (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    StockMoveDetailResponse get(@PathVariable UUID moveId) {
        return queries.get(currentUser.require(), moveId);
    }
}
