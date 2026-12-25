package com.wfp.activity.audit;

import static com.wfp.activity.audit.AuditQueryParameters.MAX_PAGE;
import static com.wfp.activity.audit.AuditQueryParameters.inRange;
import static com.wfp.activity.audit.AuditQueryParameters.present;

import com.wfp.activity.audit.dto.SellerAuditEntryResponse;
import com.wfp.activity.common.error.dto.ProblemResponse;
import com.wfp.activity.common.security.CurrentUserProvider;
import com.wfp.activity.common.validation.NoNul;
import com.wfp.activity.common.web.SortParameter;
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
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Set;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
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
 * The activity history of a seller's own data (UC-ACTIVITY-002). The seller is taken from the token; there is no
 * parameter for another seller, a warehouse or an actor.
 */
@RestController
@RequestMapping("/api/v1/audit-entries")
@Tag(name = "audit-entries")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class SellerAuditEntryController {

    /** {@code UPPER_SNAKE_CASE}, or blank for "not filtered". */
    private static final String NAME = "^\\s*$|^[A-Z][A-Z0-9_]*$";
    private static final String PROBLEM = "application/problem+json";

    private final SellerAuditQueryService queries;
    private final CurrentUserProvider currentUser;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    // an admin is refused even with a seller role on top: staff use the ops view (E2)
    @PreAuthorize("hasRole('SELLER') and !hasRole('ADMIN')")
    @Operation(operationId = "listAuditEntries", summary = "Activity history of the seller's own data (seller)",
            description = "Only seller-visible actions on the caller's own data, without details, actor identity or "
                    + "warehouse data. An action that is not visible gives an empty page. occurredFrom is inclusive, "
                    + "occurredTo exclusive.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "occurredAt with asc or desc. Default occurredAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of audit entries", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<SellerAuditEntryResponse> list(
            @RequestParam(required = false) @Pattern(regexp = NAME) String resourceType,
            @RequestParam(required = false) @Size(max = 100) @NoNul String resourceId,
            @RequestParam(required = false) @Pattern(regexp = NAME) String action,
            @RequestParam(required = false) Instant occurredFrom,
            @RequestParam(required = false) Instant occurredTo,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size, HttpServletRequest http) {
        var sort = SortParameter.parse(http.getParameterValues("sort"), Sort.by("occurredAt").descending(),
                Set.of("occurredAt"));
        var filter = new AuditEntryQueryRepository.SellerFilter(present(resourceType), present(resourceId),
                present(action), inRange("occurredFrom", occurredFrom), inRange("occurredTo", occurredTo));
        return new PagedModel<>(queries.list(currentUser.require().requireSellerId(), filter,
                PageRequest.of(page, size, sort)));
    }
}
