package com.wfp.warehouse.warehouse;

import com.wfp.warehouse.common.error.dto.ProblemResponse;
import com.wfp.warehouse.common.idempotency.IdempotencyService;
import com.wfp.warehouse.common.idempotency.RequestHasher;
import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.CurrentUserProvider;
import com.wfp.warehouse.common.web.SortParameter;
import com.wfp.warehouse.warehouse.dto.CreateWarehouseRequest;
import com.wfp.warehouse.warehouse.dto.UpdateWarehouseRequest;
import com.wfp.warehouse.warehouse.dto.WarehouseActionRequest;
import com.wfp.warehouse.warehouse.dto.WarehouseResponse;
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
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Sort;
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

@RestController
@RequestMapping("/api/v1/warehouses")
@Tag(name = "warehouses")
class WarehouseController {

    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;
    private static final String PROBLEM = "application/problem+json";
    private static final String STAFF = "hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER','ADMIN')";
    private static final String ADMIN = "hasRole('ADMIN')";

    private final WarehouseService service;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    WarehouseController(WarehouseService service, CurrentUserProvider currentUser, IdempotencyService idempotency,
                        RequestHasher hasher, JsonMapper json) {
        this.service = service;
        this.currentUser = currentUser;
        this.idempotency = idempotency;
        this.hasher = hasher;
        this.json = json;
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "createWarehouse", summary = "Create a warehouse (admin)",
            description = "The first warehouse becomes the default for inbound.")
    @ApiResponse(responseCode = "201", description = "Created",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = WarehouseResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "DUPLICATE_WAREHOUSE_CODE, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> create(
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateWarehouseRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        String hash = hasher.hash("createWarehouse", http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, "createWarehouse", hash, () -> {
            WarehouseResponse created = service.create(user, request);
            return ResponseEntity.created(URI.create("/api/v1/warehouses/" + created.id())).body(created);
        });
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "listWarehouses", summary = "List warehouses",
            description = "Admins see all warehouses, workers and managers those they are a member of. Inactive ones are included.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "code, name or createdAt with asc or desc; repeatable. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of warehouses", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<WarehouseResponse> list(
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size, HttpServletRequest http) {
        var sort = SortParameter.parse(http.getParameterValues("sort"), Sort.by("createdAt").descending(),
                Set.of("code", "name", "createdAt"));
        return new PagedModel<>(service.list(currentUser.require(), page, size, sort));
    }

    @GetMapping(value = "/{warehouseId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "getWarehouse", summary = "Get a warehouse")
    @ApiResponse(responseCode = "200", description = "The warehouse",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = WarehouseResponse.class)))
    @ApiResponse(responseCode = "400", description = "warehouseId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Not found, or the caller is not a member (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    WarehouseResponse get(@PathVariable UUID warehouseId) {
        return service.get(currentUser.require(), warehouseId);
    }

    @PutMapping(value = "/{warehouseId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "updateWarehouse", summary = "Update a warehouse (admin)",
            description = "Replaces name, address, time zone and day start. The code cannot be changed.")
    @ApiResponse(responseCode = "200", description = "The updated warehouse; unchanged, with the same version, if nothing was different",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = WarehouseResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types or warehouseId is not a UUID (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    WarehouseResponse update(@PathVariable UUID warehouseId, @Valid @RequestBody UpdateWarehouseRequest request) {
        return service.update(currentUser.require(), warehouseId, request);
    }

    @PostMapping(value = "/{warehouseId}/deactivate", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "deactivateWarehouse", summary = "Deactivate a warehouse (admin)")
    @ApiResponse(responseCode = "200", description = "The deactivated warehouse",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = WarehouseResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid warehouseId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "DEFAULT_WAREHOUSE_REQUIRED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> deactivate(@PathVariable UUID warehouseId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @RequestBody(required = false) WarehouseActionRequest request, HttpServletRequest http) {
        return action("deactivateWarehouse", idempotencyKey, request, http,
                (user, version) -> service.deactivate(user, warehouseId, version));
    }

    @PostMapping(value = "/{warehouseId}/reactivate", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "reactivateWarehouse", summary = "Reactivate a warehouse (admin)")
    @ApiResponse(responseCode = "200", description = "The reactivated warehouse",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = WarehouseResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid warehouseId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> reactivate(@PathVariable UUID warehouseId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @RequestBody(required = false) WarehouseActionRequest request, HttpServletRequest http) {
        return action("reactivateWarehouse", idempotencyKey, request, http,
                (user, version) -> service.reactivate(user, warehouseId, version));
    }

    @PostMapping(value = "/{warehouseId}/make-default-for-inbound", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "makeWarehouseDefaultForInbound", summary = "Make a warehouse the default for inbound shipments (admin)")
    @ApiResponse(responseCode = "200", description = "The default warehouse; unchanged if it already was the default",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = WarehouseResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid warehouseId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "WAREHOUSE_INACTIVE, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> makeDefaultForInbound(@PathVariable UUID warehouseId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @RequestBody(required = false) WarehouseActionRequest request, HttpServletRequest http) {
        return action("makeWarehouseDefaultForInbound", idempotencyKey, request, http,
                (user, version) -> service.makeDefaultForInbound(user, warehouseId, version));
    }

    private interface Action {
        WarehouseResponse run(CurrentUser user, Long version);
    }

    /** The warehouse ID is part of the request URI and so of the hash: a key cannot be reused for another warehouse. */
    private ResponseEntity<?> action(String operation, String idempotencyKey, WarehouseActionRequest request,
                                     HttpServletRequest http, Action action) {
        CurrentUser user = currentUser.require();
        Long version = request == null ? null : request.version();
        String hash = hasher.hash(operation, http.getRequestURI(), String.valueOf(version));
        return idempotency.execute(user.userId(), idempotencyKey, operation, hash,
                () -> ResponseEntity.ok(action.run(user, version)));
    }
}
