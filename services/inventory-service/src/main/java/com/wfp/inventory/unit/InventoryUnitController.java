package com.wfp.inventory.unit;

import com.wfp.inventory.common.error.dto.ProblemResponse;
import com.wfp.inventory.common.security.CurrentUserProvider;
import com.wfp.inventory.common.validation.NoNul;
import com.wfp.inventory.unit.dto.UnitDetailResponse;
import com.wfp.inventory.unit.dto.UnitResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Seller view of serialized units (UC-INVENTORY-002): status and history, no location (ADR-0017 C). */
@RestController
@RequestMapping("/api/v1/inventory-units")
@Tag(name = "inventory-units")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class InventoryUnitController {

    private static final String PROBLEM = "application/problem+json";
    private static final String READER = "hasAnyRole('SELLER','ADMIN')";
    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;

    private final InventoryUnitService service;
    private final CurrentUserProvider currentUser;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "listInventoryUnits", summary = "List serialized units (seller view)",
            description = "A seller sees own units only (a sellerId parameter is ignored); an admin sees all and may "
                    + "filter by sellerId. barcode is a whole barcode, case-sensitive.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "createdAt, updatedAt or barcode with asc or desc; repeatable. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of units", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<UnitResponse> list(
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) List<UnitStatus> status,
            @RequestParam(required = false) @NoNul String barcode,
            @RequestParam(required = false) String sellerId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // an empty value ("status=") is no filter
        List<UnitStatus> statuses = status == null ? List.of() : status.stream().filter(Objects::nonNull).toList();
        // read raw: Spring would split "barcode,asc" at the comma
        return new PagedModel<>(service.list(currentUser.require(), sellerId, productId, statuses, barcode,
                http.getParameterValues("sort"), page, size));
    }

    @GetMapping(value = "/{unitId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "getInventoryUnit", summary = "A serialized unit with its status history")
    @ApiResponse(responseCode = "200", description = "The unit", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "unitId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a seller or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown or another seller's unit (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    UnitDetailResponse get(@PathVariable UUID unitId) {
        return service.get(currentUser.require(), unitId);
    }
}
