package com.wfp.warehouse.backfill;

import com.wfp.warehouse.common.error.ApiException;
import com.wfp.warehouse.common.error.dto.ProblemResponse;
import com.wfp.warehouse.location.LocationService;
import com.wfp.warehouse.location.dto.LocationBackfillItem;
import com.wfp.warehouse.warehouse.WarehouseService;
import com.wfp.warehouse.warehouse.dto.WarehouseBackfillItem;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PagedModel;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * UC-WAREHOUSE-029: snapshots for the read models of other services. Not routed by the gateway; only the technical
 * role SERVICE (TL-4), so no staff scope applies and inactive rows are included.
 */
@RestController
@RequestMapping("/internal/v1")
@Tag(name = "internal")
@PreAuthorize("hasRole('SERVICE')")
class InternalSnapshotController {

    /** Keeps page * size within an int (api-conventions, section 6). */
    private static final int MAX_PAGE = 21_474_836;
    private static final String PROBLEM = "application/problem+json";
    private static final String ORDER = "Active and inactive, ordered by ID. updatedFrom (inclusive) limits the result to "
            + "rows changed since then. Keep the snapshot with the higher version.";

    /** Instants beyond these years do not fit the database type. */
    private static final Instant MIN_FROM = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant MAX_FROM = Instant.parse("9999-12-31T23:59:59.999Z");

    private final WarehouseService warehouses;
    private final LocationService locations;

    InternalSnapshotController(WarehouseService warehouses, LocationService locations) {
        this.warehouses = warehouses;
        this.locations = locations;
    }

    @GetMapping(value = "/warehouses", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listWarehouseSnapshots", summary = "Warehouse snapshots for a read-model backfill (services only)", description = ORDER)
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a service client (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<WarehouseBackfillItem> warehouses(
            @RequestParam(required = false) Instant updatedFrom,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(warehouses.snapshots(inRange(updatedFrom), PageRequest.of(page, size, Sort.by("id"))));
    }

    @GetMapping(value = "/locations", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "listLocationSnapshots", summary = "Location snapshots for a read-model backfill (services only)", description = ORDER)
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not a service client (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<LocationBackfillItem> locations(
            @RequestParam(required = false) Instant updatedFrom,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return new PagedModel<>(locations.snapshots(inRange(updatedFrom), PageRequest.of(page, size, Sort.by("id"))));
    }

    private static Instant inRange(Instant updatedFrom) {
        if (updatedFrom != null && (updatedFrom.isBefore(MIN_FROM) || updatedFrom.isAfter(MAX_FROM))) {
            throw ApiException.invalidParameter("updatedFrom", "OUT_OF_RANGE", "must be in the years 1 to 9999");
        }
        return updatedFrom;
    }
}
