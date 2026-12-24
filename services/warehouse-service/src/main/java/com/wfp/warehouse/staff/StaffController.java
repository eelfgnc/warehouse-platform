package com.wfp.warehouse.staff;

import com.wfp.warehouse.common.error.dto.ProblemResponse;
import com.wfp.warehouse.common.idempotency.IdempotencyDecision;
import com.wfp.warehouse.common.idempotency.IdempotencyService;
import com.wfp.warehouse.common.idempotency.RequestHasher;
import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.CurrentUserProvider;
import com.wfp.warehouse.common.validation.NoNul;
import com.wfp.warehouse.common.web.SortParameter;
import com.wfp.warehouse.staff.dto.CreateStaffMemberRequest;
import com.wfp.warehouse.staff.dto.OwnStaffProfileResponse;
import com.wfp.warehouse.staff.dto.StaffMemberCreatedResponse;
import com.wfp.warehouse.staff.dto.StaffMemberResponse;
import com.wfp.warehouse.staff.dto.StaffMemberSummaryResponse;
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
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Sort;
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

@RestController
@RequestMapping("/api/v1/staff-members")
@Tag(name = "staff-members")
class StaffController {

    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;
    private static final String PROBLEM = "application/problem+json";
    private static final String ADMIN = "hasRole('ADMIN')";
    private static final String MANAGER = "hasAnyRole('WAREHOUSE_MANAGER','ADMIN')";
    // admins are let in to get the 404 of a caller without a staff record (UC-WAREHOUSE-011 A2)
    private static final String STAFF = "hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER','ADMIN')";
    private static final String CREATE = "createStaffMember";

    private final StaffCreationService creation;
    private final StaffQueryService queries;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

    StaffController(StaffCreationService creation, StaffQueryService queries, CurrentUserProvider currentUser,
                    IdempotencyService idempotency, RequestHasher hasher, JsonMapper json) {
        this.creation = creation;
        this.queries = queries;
        this.currentUser = currentUser;
        this.idempotency = idempotency;
        this.hasher = hasher;
        this.json = json;
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "createStaffMember", summary = "Create a worker or manager account (admin)",
            description = "The answer holds a one-time temporary password that is shown only once.")
    @ApiResponse(responseCode = "201", description = "Created",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffMemberCreatedResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types or invalid Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown warehouse (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "USERNAME_TAKEN, EMAIL_TAKEN, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, WAREHOUSE_INACTIVE, IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "503", description = "IDENTITY_PROVIDER_UNAVAILABLE; the staff member stays in PROVISIONING", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> create(
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateStaffMemberRequest request, HttpServletRequest http) {
        CurrentUser user = currentUser.require();
        if (idempotencyKey != null) {
            String hash = hasher.hash(CREATE, http.getRequestURI(), json.writeValueAsString(request));
            // not IdempotencyService.execute: that runs in one transaction, and the record has to be committed
            // before Keycloak is called (BR-2)
            if (idempotency.begin(user.userId(), idempotencyKey, CREATE, hash)
                    instanceof IdempotencyDecision.Replay replay) {
                return ResponseEntity.status(replay.status()).location(URI.create(replay.location()))
                        .contentType(MediaType.APPLICATION_JSON).body(replay.body());
            }
        }
        boolean stored = false;
        try {
            StaffMemberCreatedResponse created = creation.create(user, request, response -> {
                if (idempotencyKey != null) {
                    idempotency.complete(user.userId(), idempotencyKey, 201, json.writeValueAsString(response),
                            location(response).toString());
                }
            });
            stored = true;
            return ResponseEntity.created(location(created)).body(created);
        } finally {
            if (!stored && idempotencyKey != null) {
                idempotency.abandon(user.userId(), idempotencyKey);
            }
        }
    }

    private static URI location(StaffMemberCreatedResponse staff) {
        return URI.create("/api/v1/staff-members/" + staff.id());
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(MANAGER)
    @Operation(operationId = "listStaffMembers", summary = "List staff members (manager, admin)",
            description = "Managers see the members of their warehouses. q is part of the username, a name or the e-mail address.")
    @Parameter(name = "sort", in = ParameterIn.QUERY,
            description = "lastName, username or createdAt with asc or desc; repeatable. Default createdAt,desc.",
            array = @ArraySchema(schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "200", description = "A page of staff members", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "Invalid query parameter (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    PagedModel<StaffMemberSummaryResponse> list(
            @RequestParam(required = false) List<StaffRole> role,
            @RequestParam(required = false) List<StaffStatus> status,
            @RequestParam(required = false) UUID warehouseId,
            @RequestParam(required = false) @NoNul String q,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size, HttpServletRequest http) {
        var sort = SortParameter.parse(http.getParameterValues("sort"), Sort.by("createdAt").descending(),
                Set.of("lastName", "username", "createdAt"));
        // an empty value ("role=") is no filter
        return new PagedModel<>(queries.list(currentUser.require(), present(role), present(status), warehouseId, q,
                page, size, sort));
    }

    private static <T> List<T> present(List<T> values) {
        return values == null ? null : values.stream().filter(Objects::nonNull).toList();
    }

    @GetMapping(value = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(STAFF)
    @Operation(operationId = "getOwnStaffProfile", summary = "Get the caller's staff profile and warehouses")
    @ApiResponse(responseCode = "200", description = "The profile",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = OwnStaffProfileResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "The caller has no staff record (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    OwnStaffProfileResponse me() {
        return queries.me(currentUser.require());
    }

    @GetMapping(value = "/{staffMemberId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(MANAGER)
    @Operation(operationId = "getStaffMember", summary = "Get a staff member (manager, admin)")
    @ApiResponse(responseCode = "200", description = "The staff member",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffMemberResponse.class)))
    @ApiResponse(responseCode = "400", description = "staffMemberId is not a UUID (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Not found, or not in the caller's warehouses (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    StaffMemberResponse get(@PathVariable UUID staffMemberId) {
        return queries.get(currentUser.require(), staffMemberId);
    }
}
