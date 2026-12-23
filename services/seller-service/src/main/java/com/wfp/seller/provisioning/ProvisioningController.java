package com.wfp.seller.provisioning;

import com.wfp.seller.common.error.dto.ProblemResponse;
import com.wfp.seller.common.idempotency.IdempotencyService;
import com.wfp.seller.common.idempotency.RequestHasher;
import com.wfp.seller.common.security.CurrentUser;
import com.wfp.seller.common.security.CurrentUserProvider;
import com.wfp.seller.seller.dto.SellerResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/sellers")
@Tag(name = "sellers")
class ProvisioningController {

    private static final String PROBLEM = "application/problem+json";
    private static final String OPERATION = "retrySellerProvisioning";

    private final ProvisioningService service;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;

    ProvisioningController(ProvisioningService service, CurrentUserProvider currentUser,
                           IdempotencyService idempotency, RequestHasher hasher) {
        this.service = service;
        this.currentUser = currentUser;
        this.idempotency = idempotency;
        this.hasher = hasher;
    }

    @PostMapping(value = "/{sellerId}/retry-provisioning", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(operationId = OPERATION, summary = "Run the Keycloak sync of a seller again (admin)",
            description = "Allowed in any provisioning status. The sync runs in the background shortly after.")
    @ApiResponse(responseCode = "200", description = "The seller with the state of the sync",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = SellerResponse.class)))
    @ApiResponse(responseCode = "400", description = "Invalid sellerId or Idempotency-Key (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> retry(@PathVariable UUID sellerId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            HttpServletRequest http) {
        CurrentUser admin = currentUser.require();
        String hash = hasher.hash(OPERATION, http.getRequestURI(), "");
        return idempotency.execute(admin.userId(), idempotencyKey, OPERATION, hash,
                () -> ResponseEntity.ok(service.retry(admin, sellerId)));
    }
}
