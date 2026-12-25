package com.wfp.inventory.quarantine;

import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.error.dto.ProblemResponse;
import com.wfp.inventory.common.idempotency.IdempotencyService;
import com.wfp.inventory.common.idempotency.RequestHasher;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.security.CurrentUserProvider;
import com.wfp.inventory.quarantine.dto.RecordDisposalRequest;
import com.wfp.inventory.quarantine.dto.StaffQuarantineLotDetailResponse;
import com.wfp.inventory.quarantine.dto.StaffQuarantineLotResponse;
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

/**
 * Staff view of quarantine lots and the recording of a disposal (UC-INVENTORY-005, UC-INVENTORY-007), limited to the
 * caller's warehouses.
 */
@RestController
@RequestMapping("/api/v1/ops/quarantine-lots")
@Tag(name = "ops-quarantine-lots")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StaffQuarantineLotController {

    private static final String PROBLEM = "application/problem+json";
    private static final String READER = "hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER','ADMIN')";
    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;

    private static final String RECORD_DISPOSAL = "recordQuarantineDisposal";

    private final QuarantineLotQueryService service;
    private final QuarantineDisposalService disposals;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "listStaffQuarantineLots", summary = "List quarantine lots with their location (staff view)",
            description = "Workers and managers see the lots of their warehouses, admins all. A warehouseId outside "
                    + "the scope gives an empty page.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "createdAt with asc or desc. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of lots", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not warehouse staff or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<StaffQuarantineLotResponse> list(
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) UUID sellerId,
            @RequestParam(required = false) List<LotStatus> status,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // an empty value ("status=") is no filter
        List<LotStatus> statuses = status == null ? List.of() : status.stream().filter(Objects::nonNull).toList();
        // read raw: Spring would split "createdAt,asc" at the comma
        return new PagedModel<>(service.listForStaff(currentUser.require(), sellerId, warehouseId, statuses,
                http.getParameterValues("sort"), page, size));
    }

    @GetMapping(value = "/{lotId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "getStaffQuarantineLot", summary = "A quarantine lot with location, reasons, photos and units (staff view)")
    @ApiResponse(responseCode = "200", description = "The lot", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "lotId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not warehouse staff or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown lot or outside the caller's warehouses (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    StaffQuarantineLotDetailResponse get(@PathVariable UUID lotId) {
        return service.getForStaff(currentUser.require(), lotId);
    }

    @PostMapping(value = "/{lotId}/record-disposal", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER')")
    @Operation(operationId = RECORD_DISPOSAL, summary = "Record that the goods of a lot were disposed of (staff)")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER, required = true,
            description = "UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "200", description = "The lot, status DISPOSED",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffQuarantineLotDetailResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid lotId, or a missing or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a warehouse worker or manager (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown lot or outside the caller's warehouses (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "LOT_NOT_AWAITING_DISPOSAL, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> recordDisposal(@PathVariable UUID lotId,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody RecordDisposalRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        if (idempotencyKey == null) {
            throw ApiException.invalidParameter(IdempotencyService.HEADER, "REQUIRED", "is required");
        }
        String hash = hasher.hash(RECORD_DISPOSAL, http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, RECORD_DISPOSAL, hash,
                () -> ResponseEntity.ok(disposals.record(user, lotId, request)));
    }
}
