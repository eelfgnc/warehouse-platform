package com.wfp.inventory.occupancy;

import com.wfp.inventory.common.error.dto.ProblemResponse;
import com.wfp.inventory.common.security.CurrentUserProvider;
import com.wfp.inventory.occupancy.dto.LocationOccupancyResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Internal API, not routed by the gateway: a forwarded Manager or Admin token, or the role SERVICE (TL-4, PO-5). */
@RestController
@RequestMapping("/internal/v1/locations")
@Tag(name = "internal")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class LocationOccupancyController {

    private static final String PROBLEM = "application/problem+json";

    private final LocationOccupancyService service;
    private final CurrentUserProvider currentUser;

    @GetMapping(path = "/{locationId}/occupancy", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('WAREHOUSE_MANAGER','ADMIN','SERVICE')")
    @Operation(operationId = "getLocationOccupancy", summary = "Does this location hold any stock?",
            description = "Read-only. A location that inventory does not know is a 200 with occupied = false.")
    @ApiResponse(responseCode = "200", description = "The answer", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "locationId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Role not allowed (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Manager token and a location of another warehouse (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    LocationOccupancyResponse occupancy(@PathVariable UUID locationId) {
        return service.occupancy(currentUser.require(), locationId);
    }
}
