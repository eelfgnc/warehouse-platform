package com.wfp.activity.audit;

import com.wfp.activity.audit.dto.AuditEntryResponse;
import com.wfp.activity.common.error.ApiException;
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
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PagedModel;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The staff view of the audit log (UC-ACTIVITY-003). Read only: there is no update or delete (BR-4). */
@RestController
@RequestMapping("/api/v1/ops/audit-entries")
@Tag(name = "ops-audit-entries")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class OpsAuditEntryController {

    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;
    /** The range of the stored {@code occurredAt} values; PostgreSQL cannot compare with every Java instant. */
    private static final Instant EARLIEST = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59.999Z");
    private static final String PROBLEM = "application/problem+json";
    private static final String MANAGER = "hasAnyRole('WAREHOUSE_MANAGER','ADMIN')";

    private final AuditQueryService queries;
    private final CurrentUserProvider currentUser;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(MANAGER)
    @Operation(operationId = "listOpsAuditEntries", summary = "Query the audit log (manager, admin)",
            description = "Managers see entries of their warehouses and entries without a warehouse; a warehouseId "
                    + "outside their warehouses gives an empty page. occurredFrom is inclusive, occurredTo exclusive.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "occurredAt with asc or desc. Default occurredAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of audit entries", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<AuditEntryResponse> list(
            @RequestParam(required = false) @Size(max = 255) @NoNul String actorId,
            @RequestParam(required = false) UUID sellerId,
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) @NoNul String resourceType,
            @RequestParam(required = false) @NoNul String resourceId,
            @RequestParam(required = false) @NoNul String action,
            @RequestParam(required = false) Instant occurredFrom,
            @RequestParam(required = false) Instant occurredTo,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size, HttpServletRequest http) {
        var sort = SortParameter.parse(http.getParameterValues("sort"), Sort.by("occurredAt").descending(),
                Set.of("occurredAt"));
        var filter = new AuditEntryQueryRepository.Filter(present(actorId), sellerId, warehouseId,
                present(resourceType), present(resourceId), present(action),
                inRange("occurredFrom", occurredFrom), inRange("occurredTo", occurredTo));
        return new PagedModel<>(queries.list(currentUser.require(), filter, PageRequest.of(page, size, sort)));
    }

    @GetMapping(value = "/{entryId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(MANAGER)
    @Operation(operationId = "getOpsAuditEntry", summary = "Get an audit entry (manager, admin)")
    @ApiResponse(responseCode = "200", description = "The entry",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AuditEntryResponse.class)))
    @ApiResponse(responseCode = "400", description = "entryId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Not found, or not in the caller's warehouses (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    AuditEntryResponse get(@PathVariable UUID entryId) {
        return queries.get(currentUser.require(), entryId);
    }

    /** An empty value ({@code action=}) is no filter. */
    private static String present(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static Instant inRange(String name, Instant value) {
        if (value != null && (value.isBefore(EARLIEST) || value.isAfter(LATEST))) {
            throw ApiException.invalidParameter(name, "OUT_OF_RANGE", "is out of range");
        }
        return value;
    }
}
