package com.wfp.seller.application;

import com.wfp.seller.application.dto.OwnApplicationResponse;
import com.wfp.seller.application.dto.SubmitApplicationRequest;
import com.wfp.seller.common.error.dto.ProblemResponse;
import com.wfp.seller.common.idempotency.IdempotencyService;
import com.wfp.seller.common.idempotency.RequestHasher;
import com.wfp.seller.common.security.CurrentUser;
import com.wfp.seller.common.security.CurrentUserProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** The only endpoints of the platform that accept a caller without any role (UC-SELLER-001 BR-1). */
@RestController
@RequestMapping("/api/v1/seller-applications")
@Tag(name = "seller-applications")
class SellerApplicationController {

    private static final String PROBLEM = "application/problem+json";
    /** No role, or SELLER: a seller gets 409 on submit and may read the approved application (TL-18). */
    private static final String APPLICANT =
            "!hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER','ADMIN','SERVICE')";

    private final SellerApplicationService service;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    SellerApplicationController(SellerApplicationService service, CurrentUserProvider currentUser,
                                IdempotencyService idempotency, RequestHasher hasher,
                                JsonMapper json) {
        this.service = service;
        this.currentUser = currentUser;
        this.idempotency = idempotency;
        this.hasher = hasher;
        this.json = json;
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(APPLICANT)
    @Operation(operationId = "submitSellerApplication", summary = "Apply as a seller (user without a role)",
            description = "The applicant and the e-mail address are taken from the token.")
    @ApiResponse(responseCode = "201", description = "Submitted, status PENDING",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = OwnApplicationResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Staff, admin or service caller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "ALREADY_A_SELLER, APPLICATION_ALREADY_PENDING, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> submit(
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody SubmitApplicationRequest request,
            @Parameter(hidden = true) @AuthenticationPrincipal Jwt token, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        String hash = hasher.hash("submitSellerApplication", http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, "submitSellerApplication", hash, () -> {
            OwnApplicationResponse created = service.submit(user, token.getClaimAsString("email"), request);
            return ResponseEntity.created(URI.create("/api/v1/seller-applications/" + created.id())).body(created);
        });
    }

    @GetMapping(value = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(APPLICANT)
    @Operation(operationId = "getOwnSellerApplication", summary = "The caller's latest application")
    @ApiResponse(responseCode = "200", description = "The latest application", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Staff, admin or service caller (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "The caller never applied (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    OwnApplicationResponse me() {
        return service.latest(currentUser.require());
    }
}
