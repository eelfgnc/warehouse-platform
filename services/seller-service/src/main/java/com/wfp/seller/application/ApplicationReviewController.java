package com.wfp.seller.application;

import com.wfp.seller.application.dto.ApplicationResponse;
import com.wfp.seller.application.dto.ApplicationSummaryResponse;
import com.wfp.seller.application.dto.ApproveApplicationRequest;
import com.wfp.seller.application.dto.RejectApplicationRequest;
import com.wfp.seller.common.error.dto.ProblemResponse;
import com.wfp.seller.common.idempotency.IdempotencyService;
import com.wfp.seller.common.idempotency.RequestHasher;
import com.wfp.seller.common.security.CurrentUser;
import com.wfp.seller.common.security.CurrentUserProvider;
import com.wfp.seller.common.validation.NoNul;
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
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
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

/** UC-SELLER-003 to 005: the Admin's endpoints. The applicant's own are in {@link SellerApplicationController}. */
@RestController
@RequestMapping("/api/v1/seller-applications")
@Tag(name = "seller-applications")
class ApplicationReviewController {

    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;
    private static final String PROBLEM = "application/problem+json";
    private static final String ADMIN = "hasRole('ADMIN')";

    private final ApplicationReviewService service;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    ApplicationReviewController(ApplicationReviewService service, CurrentUserProvider currentUser,
                                IdempotencyService idempotency, RequestHasher hasher, JsonMapper json) {
        this.service = service;
        this.currentUser = currentUser;
        this.idempotency = idempotency;
        this.hasher = hasher;
        this.json = json;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "listSellerApplications", summary = "List seller applications (admin)",
            description = "q matches company name, contact name and e-mail (substring, any case) or the exact tax "
                    + "number. submittedFrom is inclusive, submittedTo exclusive.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "submittedAt or companyName with asc or desc; repeatable. Default submittedAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<ApplicationSummaryResponse> list(
            @RequestParam(required = false) List<ApplicationStatus> status,
            @RequestParam(required = false) @NoNul String q,
            @RequestParam(required = false) Instant submittedFrom,
            @RequestParam(required = false) Instant submittedTo,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest http) {
        // read raw: Spring would split "companyName,asc" at the comma
        String[] rawSort = http.getParameterValues("sort");
        ApplicationSort sort = ApplicationSort.parse(rawSort == null ? null : Arrays.asList(rawSort));
        // an empty value ("status=") is no filter
        List<ApplicationStatus> statuses = status == null ? null : status.stream().filter(Objects::nonNull).toList();
        var filter = new ApplicationFilter(statuses, Text.stripToNull(q), submittedFrom, submittedTo);
        return new PagedModel<>(service.list(filter, sort, page, size));
    }

    @GetMapping(value = "/{applicationId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "getSellerApplication", summary = "Get a seller application (admin)")
    @ApiResponse(responseCode = "200", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "applicationId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ApplicationResponse get(@PathVariable UUID applicationId) {
        return service.get(applicationId);
    }

    @PostMapping(value = "/{applicationId}/approve", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "approveSellerApplication", summary = "Approve a pending application (admin)",
            description = "Creates the seller and queues the Keycloak sync.")
    @ApiResponse(responseCode = "200", description = "The approved application",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApplicationResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid applicationId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "APPLICATION_NOT_PENDING, CONCURRENT_MODIFICATION, ALREADY_A_SELLER, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> approve(@PathVariable UUID applicationId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody ApproveApplicationRequest request, HttpServletRequest http) {
        CurrentUser admin = currentUser.require();
        return action("approveSellerApplication", admin, idempotencyKey, request, http,
                () -> service.approve(admin, applicationId, request));
    }

    @PostMapping(value = "/{applicationId}/reject", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "rejectSellerApplication", summary = "Reject a pending application with a reason (admin)")
    @ApiResponse(responseCode = "200", description = "The rejected application",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = ApplicationResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid applicationId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "APPLICATION_NOT_PENDING, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "REJECTION_REASON_REQUIRED, VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> reject(@PathVariable UUID applicationId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody RejectApplicationRequest request, HttpServletRequest http) {
        CurrentUser admin = currentUser.require();
        return action("rejectSellerApplication", admin, idempotencyKey, request, http,
                () -> service.reject(admin, applicationId, request));
    }

    /** The application ID is part of the request URI and so of the hash: a key cannot be reused for another one. */
    private ResponseEntity<?> action(String operation, CurrentUser admin, String idempotencyKey, Object request,
                                     HttpServletRequest http, Supplier<ApplicationResponse> change) {
        String hash = hasher.hash(operation, http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(admin.userId(), idempotencyKey, operation, hash, () -> ResponseEntity.ok(change.get()));
    }
}
