package com.wfp.inventory.availability;

import com.wfp.inventory.availability.dto.AvailabilityCheckRequest;
import com.wfp.inventory.availability.dto.AvailabilityCheckResponse;
import com.wfp.inventory.common.error.dto.ProblemResponse;
import com.wfp.inventory.common.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Internal API, not routed by the gateway: a forwarded seller or Admin token, or the role SERVICE (TL-32). */
@RestController
@RequestMapping("/internal/v1/availability-checks")
@Tag(name = "internal")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AvailabilityController {

    private static final String PROBLEM = "application/problem+json";

    private final AvailabilityService service;
    private final CurrentUserProvider currentUser;

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('SELLER','ADMIN','SERVICE')")
    @Operation(operationId = "checkAvailability", summary = "Can one warehouse ship all these lines?",
            description = "Read-only pre-check; nothing is reserved. An answer with fulfillable = false is a 200.")
    @ApiResponse(responseCode = "200", description = "The answer", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Malformed JSON or wrong types (MALFORMED_REQUEST)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Role not allowed (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    AvailabilityCheckResponse check(@Valid @RequestBody AvailabilityCheckRequest request) {
        return service.check(currentUser.require(), request);
    }
}
