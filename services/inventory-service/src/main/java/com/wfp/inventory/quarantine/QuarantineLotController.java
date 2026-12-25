package com.wfp.inventory.quarantine;

import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.error.dto.ProblemResponse;
import com.wfp.inventory.common.idempotency.IdempotencyService;
import com.wfp.inventory.common.idempotency.RequestHasher;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.security.CurrentUserProvider;
import com.wfp.inventory.quarantine.dto.DecideQuarantineLotRequest;
import com.wfp.inventory.quarantine.dto.QuarantineLotDetailResponse;
import com.wfp.inventory.quarantine.dto.QuarantineLotResponse;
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
 * Seller view of quarantine lots and the seller's decision (UC-INVENTORY-005, UC-INVENTORY-006): no warehouse, location
 * or staff data (ADR-0017 C).
 */
@RestController
@RequestMapping("/api/v1/quarantine-lots")
@Tag(name = "quarantine-lots")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class QuarantineLotController {

    private static final String PROBLEM = "application/problem+json";
    private static final String READER = "hasAnyRole('SELLER','ADMIN')";
    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;

    private static final String DECIDE = "decideQuarantineLot";

    private final QuarantineLotQueryService service;
    private final QuarantineDecisionService decisions;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "listQuarantineLots", summary = "List quarantine lots (seller view)",
            description = "A seller sees own lots only (a sellerId parameter is ignored); an admin sees all and may "
                    + "filter by sellerId.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "createdAt with asc or desc. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of lots", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<QuarantineLotResponse> list(
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) String sellerId,
            @RequestParam(required = false) List<LotStatus> status,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // an empty value ("status=") is no filter
        List<LotStatus> statuses = status == null ? List.of() : status.stream().filter(Objects::nonNull).toList();
        // read raw: Spring would split "createdAt,asc" at the comma
        return new PagedModel<>(service.list(currentUser.require(), sellerId, productId, statuses,
                http.getParameterValues("sort"), page, size));
    }

    @GetMapping(value = "/{lotId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "getQuarantineLot", summary = "A quarantine lot with reasons, photos and units (seller view)")
    @ApiResponse(responseCode = "200", description = "The lot", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "lotId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's lot (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    QuarantineLotDetailResponse get(@PathVariable UUID lotId) {
        return service.get(currentUser.require(), lotId);
    }

    @PostMapping(value = "/{lotId}/decide", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('SELLER')")
    @Operation(operationId = DECIDE, summary = "Decide what happens to a lot (seller); the decision is final")
    @Parameter(name = IdempotencyService.HEADER, in = ParameterIn.HEADER, required = true,
            description = "UUID of this request; a repeated request returns the first answer",
            schema = @Schema(type = "string", maxLength = 64))
    @ApiResponse(responseCode = "200", description = "The lot, status DISPOSAL_REQUESTED or RETURN_REQUESTED",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = QuarantineLotDetailResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid lotId, or a missing or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's lot (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "QUARANTINE_DECISION_ALREADY_MADE, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "RETURN_RECIPIENT_REQUIRED, VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> decide(@PathVariable UUID lotId,
            @Parameter(hidden = true) @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody DecideQuarantineLotRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        if (idempotencyKey == null) {
            throw ApiException.invalidParameter(IdempotencyService.HEADER, "REQUIRED", "is required");
        }
        // only the hash of the body is stored with the key; the stored response expires after 24 hours (BR-6)
        String hash = hasher.hash(DECIDE, http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, DECIDE, hash,
                () -> ResponseEntity.ok(decisions.decide(user, lotId, request)));
    }
}
