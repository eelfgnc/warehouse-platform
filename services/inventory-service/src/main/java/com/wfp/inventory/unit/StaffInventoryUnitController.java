package com.wfp.inventory.unit;

import com.wfp.inventory.common.error.dto.ProblemResponse;
import com.wfp.inventory.common.security.CurrentUserProvider;
import com.wfp.inventory.common.validation.NoNul;
import com.wfp.inventory.unit.dto.StaffUnitDetailResponse;
import com.wfp.inventory.unit.dto.StaffUnitResponse;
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

/** Staff view of serialized units (UC-INVENTORY-003), limited to the caller's warehouses. */
@RestController
@RequestMapping("/api/v1/ops/inventory-units")
@Tag(name = "ops-inventory-units")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StaffInventoryUnitController {

    private static final String PROBLEM = "application/problem+json";
    private static final String READER = "hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER','ADMIN')";
    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;

    private final InventoryUnitService service;
    private final CurrentUserProvider currentUser;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "listStaffInventoryUnits", summary = "List serialized units with their location (staff view)",
            description = "Workers and managers see the units of their warehouses, admins all. A warehouseId or "
                    + "locationId outside the scope gives an empty page. barcode is a whole barcode, case-sensitive.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "createdAt, updatedAt or barcode with asc or desc; repeatable. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of units", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not warehouse staff or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<StaffUnitResponse> list(
            @RequestParam(required = false) @NoNul String barcode,
            @RequestParam(required = false) UUID productId,
            @RequestParam(required = false) List<UnitStatus> status,
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) UUID locationId,
            @RequestParam(required = false) UUID sellerId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // an empty value ("status=") is no filter
        List<UnitStatus> statuses = status == null ? List.of() : status.stream().filter(Objects::nonNull).toList();
        // read raw: Spring would split "barcode,asc" at the comma
        return new PagedModel<>(service.listForStaff(currentUser.require(), sellerId, productId, statuses, barcode,
                warehouseId, locationId, http.getParameterValues("sort"), page, size));
    }

    @GetMapping(value = "/{unitId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(READER)
    @Operation(operationId = "getStaffInventoryUnit", summary = "A serialized unit with its location and full history (staff view)")
    @ApiResponse(responseCode = "200", description = "The unit", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "unitId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not warehouse staff or admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown unit or outside the caller's warehouses (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    StaffUnitDetailResponse get(@PathVariable UUID unitId) {
        return service.getForStaff(currentUser.require(), unitId);
    }
}
