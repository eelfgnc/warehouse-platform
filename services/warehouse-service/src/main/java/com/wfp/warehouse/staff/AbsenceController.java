package com.wfp.warehouse.staff;

import com.wfp.warehouse.common.error.ApiException;
import com.wfp.warehouse.common.error.dto.ProblemResponse;
import com.wfp.warehouse.common.idempotency.IdempotencyService;
import com.wfp.warehouse.common.idempotency.RequestHasher;
import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.CurrentUserProvider;
import com.wfp.warehouse.common.web.SortParameter;
import com.wfp.warehouse.staff.dto.AbsenceResponse;
import com.wfp.warehouse.staff.dto.CreateAbsenceRequest;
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
import java.net.URI;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PagedModel;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/** UC-WAREHOUSE-018 to 020. */
@RestController
@RequestMapping("/api/v1/staff-members/{staffMemberId}/absences")
@Tag(name = "staff-absences")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AbsenceController {

    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;
    private static final String PROBLEM = "application/problem+json";
    private static final String MANAGER = "hasAnyRole('WAREHOUSE_MANAGER','ADMIN')";
    private static final String STAFF = "hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER','ADMIN')";

    private final AbsenceService service;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(MANAGER)
    @Operation(operationId = "createStaffAbsence", summary = "Record an absence (manager, admin)",
            description = "Both dates are inclusive. If it covers today in a warehouse, the member's tasks there that "
                    + "are not started are reassigned.")
    @ApiResponse(responseCode = "201", description = "Created",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = AbsenceResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, a non-date value, invalid staffMemberId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Not found, or not in the caller's warehouses (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "ABSENCE_OVERLAPS, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> create(@PathVariable UUID staffMemberId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateAbsenceRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        String hash = hasher.hash("createStaffAbsence", http.getRequestURI(), json.writeValueAsString(request));
        return idempotency.execute(user.userId(), idempotencyKey, "createStaffAbsence", hash, () -> {
            AbsenceResponse created = service.record(user, staffMemberId, request);
            return ResponseEntity.created(
                    URI.create("/api/v1/staff-members/" + staffMemberId + "/absences/" + created.id()))
                    .body(created);
        });
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "listStaffAbsences", summary = "List the absences of a staff member",
            description = "Workers see their own, managers those of the staff of their warehouses. from and to "
                    + "(inclusive) keep the absences that overlap the range.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "fromDate or createdAt with asc or desc; repeatable. Default fromDate,asc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of absences", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter or from after to (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Not found, not in the caller's warehouses, or a worker asking for someone else (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<AbsenceResponse> list(@PathVariable UUID staffMemberId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size, HttpServletRequest http) {
        var sort = SortParameter.parse(http.getParameterValues("sort"), Sort.by("fromDate"),
                Set.of("fromDate", "createdAt"));
        requireYear("from", from);
        requireYear("to", to);
        if (from != null && to != null && from.isAfter(to)) {
            throw ApiException.invalidParameter("from", "AFTER_TO", "must not be after to");
        }
        return new PagedModel<>(service.list(currentUser.require(), staffMemberId, from, to, page, size, sort));
    }

    private static void requireYear(String name, LocalDate date) {
        if (date != null && (date.getYear() < 1 || date.getYear() > 9999)) {
            throw ApiException.invalidParameter(name, "OUT_OF_RANGE", "must have a year from 0001 to 9999");
        }
    }

    @DeleteMapping("/{absenceId}")
    @PreAuthorize(MANAGER)
    @Operation(operationId = "deleteStaffAbsence", summary = "Remove a current or future absence (manager, admin)",
            description = "Afterwards the unassigned tasks of the member's warehouses are retried.")
    @ApiResponse(responseCode = "204", description = "Removed", content = @Content)
    @ApiResponse(responseCode = "400", description = "An ID is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown staff member or absence, or out of scope (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "The absence is past (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<Void> delete(@PathVariable UUID staffMemberId, @PathVariable UUID absenceId) {
        service.remove(currentUser.require(), staffMemberId, absenceId);
        return ResponseEntity.noContent().build();
    }
}
