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
import com.wfp.warehouse.staff.dto.ReplaceStaffWarehousesRequest;
import com.wfp.warehouse.staff.dto.StaffActionRequest;
import com.wfp.warehouse.staff.dto.StaffMemberCreatedResponse;
import com.wfp.warehouse.staff.dto.StaffMemberResponse;
import com.wfp.warehouse.staff.dto.StaffMemberSummaryResponse;
import com.wfp.warehouse.staff.dto.StaffPasswordResetResponse;
import com.wfp.warehouse.staff.dto.UpdateStaffMemberRequest;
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
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PagedModel;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/staff-members")
@Tag(name = "staff-members")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StaffController {

    /** Largest page index that cannot overflow {@code page * size} for size <= 100. */
    private static final int MAX_PAGE = 21_474_836;
    /** Keeps the query string small enough for the default request-line limits; a page can hold them all. */
    private static final int MAX_USER_IDS = 50;
    private static final String PROBLEM = "application/problem+json";
    private static final String ADMIN = "hasRole('ADMIN')";
    private static final String MANAGER = "hasAnyRole('WAREHOUSE_MANAGER','ADMIN')";
    // admins are let in to get the 404 of a caller without a staff record (UC-WAREHOUSE-011 A2)
    private static final String STAFF = "hasAnyRole('WAREHOUSE_WORKER','WAREHOUSE_MANAGER','ADMIN')";
    private static final String CREATE = "createStaffMember";

    private final StaffCreationService creation;
    private final StaffQueryService queries;
    private final StaffChangeService changes;
    private final CurrentUserProvider currentUser;
    private final IdempotencyService idempotency;
    private final RequestHasher hasher;
    private final JsonMapper json;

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
            description = "Managers see the members of their warehouses. q is part of the username, a name or the e-mail address. userId looks members up by their user ID; a user ID that is unknown or not visible to the caller is left out.")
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
            @Parameter(description = "User IDs (token sub), repeatable, at most 50. Use size to get all of them in one page.")
            @RequestParam(required = false) @Size(max = MAX_USER_IDS) List<UUID> userId,
            @RequestParam(defaultValue = "0") @Min(0) @Max(MAX_PAGE) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size, HttpServletRequest http) {
        var sort = SortParameter.parse(http.getParameterValues("sort"), Sort.by("createdAt").descending(),
                Set.of("lastName", "username", "createdAt"));
        // an empty value ("role=") is no filter
        return new PagedModel<>(queries.list(currentUser.require(), present(role), present(status), warehouseId, q,
                present(userId), page, size, sort));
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

    @PutMapping(value = "/{staffMemberId}", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "updateStaffMember", summary = "Update a staff member (admin)",
            description = "Names, e-mail and role; the username only while no account is linked. Keycloak follows through the sync job.")
    @ApiResponse(responseCode = "200", description = "The staff member; unchanged, with the same version, if nothing was different",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffMemberResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types or staffMemberId is not a UUID (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION, USERNAME_TAKEN, EMAIL_TAKEN", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, also a username change of a linked account", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    StaffMemberResponse update(@PathVariable UUID staffMemberId, @Valid @RequestBody UpdateStaffMemberRequest request) {
        return changes.update(currentUser.require(), staffMemberId, request);
    }

    @PutMapping(value = "/{staffMemberId}/warehouses", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "replaceStaffMemberWarehouses", summary = "Replace the warehouses of a staff member (admin)")
    @ApiResponse(responseCode = "200", description = "The staff member; unchanged, with the same version, if the set is the current one",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffMemberResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types or staffMemberId is not a UUID (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "Unknown staff member or added warehouse (RESOURCE_NOT_FOUND)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "CONCURRENT_MODIFICATION", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "VALIDATION_FAILED, WAREHOUSE_INACTIVE", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    StaffMemberResponse replaceWarehouses(@PathVariable UUID staffMemberId,
            @Valid @RequestBody ReplaceStaffWarehousesRequest request) {
        return changes.replaceWarehouses(currentUser.require(), staffMemberId, request);
    }

    @PostMapping(value = "/{staffMemberId}/deactivate", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "deactivateStaffMember", summary = "Deactivate a staff member (admin)")
    @ApiResponse(responseCode = "200", description = "The deactivated staff member",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffMemberResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid staffMemberId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> deactivate(@PathVariable UUID staffMemberId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @RequestBody(required = false) StaffActionRequest request, HttpServletRequest http) {
        return action("deactivateStaffMember", idempotencyKey, request, http,
                (user, version) -> changes.deactivate(user, staffMemberId, version));
    }

    @PostMapping(value = "/{staffMemberId}/reactivate", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "reactivateStaffMember", summary = "Reactivate a staff member (admin)")
    @ApiResponse(responseCode = "200", description = "The reactivated staff member",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffMemberResponse.class)))
    @ApiResponse(responseCode = "400", description = "Malformed JSON, wrong types, invalid staffMemberId or Idempotency-Key (MALFORMED_REQUEST, VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION, CONCURRENT_MODIFICATION, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> reactivate(@PathVariable UUID staffMemberId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            @RequestBody(required = false) StaffActionRequest request, HttpServletRequest http) {
        return action("reactivateStaffMember", idempotencyKey, request, http,
                (user, version) -> changes.reactivate(user, staffMemberId, version));
    }

    @PostMapping(value = "/{staffMemberId}/reset-password", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "resetStaffMemberPassword", summary = "Reset the password of a staff member (admin)",
            description = "Sets a one-time temporary password that is shown only once and ends all sessions.")
    @ApiResponse(responseCode = "200", description = "The new password; a replay has none",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffPasswordResetResponse.class)))
    @ApiResponse(responseCode = "400", description = "Invalid staffMemberId or Idempotency-Key (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION (no account yet or inactive), IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "503", description = "IDENTITY_PROVIDER_UNAVAILABLE", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> resetPassword(@PathVariable UUID staffMemberId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            HttpServletRequest http) {
        return onceWithSecret("resetStaffMemberPassword", idempotencyKey, http,
                (user, store) -> creation.resetPassword(staffMemberId, store::accept));
    }

    @PostMapping(value = "/{staffMemberId}/retry-provisioning", produces = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(ADMIN)
    @Operation(operationId = "retryStaffMemberProvisioning", summary = "Retry the provisioning of a staff member (admin)",
            description = "Without an account: creates it and returns a new one-time password. With an account: "
                    + "queues the Keycloak sync again, without a password.")
    @ApiResponse(responseCode = "200", description = "The staff member; a password only if the account was created now",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = StaffMemberCreatedResponse.class)))
    @ApiResponse(responseCode = "400", description = "Invalid staffMemberId or Idempotency-Key (VALIDATION_FAILED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin (ACCESS_DENIED)", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "404", description = "RESOURCE_NOT_FOUND", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "409", description = "INVALID_STATE_TRANSITION (inactive without an account), CONCURRENT_MODIFICATION (a creation is running), USERNAME_TAKEN, EMAIL_TAKEN, IDEMPOTENCY_KEY_IN_PROGRESS", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "422", description = "IDEMPOTENCY_KEY_REUSED", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    @ApiResponse(responseCode = "503", description = "IDENTITY_PROVIDER_UNAVAILABLE; the staff member stays in PROVISIONING", content = @Content(mediaType = PROBLEM, schema = @Schema(implementation = ProblemResponse.class)))
    ResponseEntity<?> retryProvisioning(@PathVariable UUID staffMemberId,
            @RequestHeader(name = IdempotencyService.HEADER, required = false) String idempotencyKey,
            HttpServletRequest http) {
        return onceWithSecret("retryStaffMemberProvisioning", idempotencyKey, http,
                (user, store) -> creation.retry(user, staffMemberId, store::accept));
    }

    private interface SecretAction<T> {
        /** {@code store} takes the answer without the password, in the last transaction of the action. */
        T run(CurrentUser user, Consumer<T> store);
    }

    /**
     * Like {@link #create}: the action calls Keycloak outside a transaction, so {@code IdempotencyService.execute}
     * cannot wrap it. A replay returns the stored {@code 200} and runs nothing.
     */
    private <T> ResponseEntity<?> onceWithSecret(String operation, String idempotencyKey, HttpServletRequest http,
                                                 SecretAction<T> action) {
        CurrentUser user = currentUser.require();
        if (idempotencyKey != null) {
            String hash = hasher.hash(operation, http.getRequestURI(), "");
            if (idempotency.begin(user.userId(), idempotencyKey, operation, hash)
                    instanceof IdempotencyDecision.Replay replay) {
                return ResponseEntity.status(replay.status()).contentType(MediaType.APPLICATION_JSON)
                        .body(replay.body());
            }
        }
        boolean stored = false;
        try {
            T result = action.run(user, response -> {
                if (idempotencyKey != null) {
                    idempotency.complete(user.userId(), idempotencyKey, 200, json.writeValueAsString(response), null);
                }
            });
            stored = true;
            return ResponseEntity.ok(result);
        } finally {
            if (!stored && idempotencyKey != null) {
                idempotency.abandon(user.userId(), idempotencyKey);
            }
        }
    }

    private interface Action {
        StaffMemberResponse run(CurrentUser user, Long version);
    }

    /** The staff member ID is part of the request URI and so of the hash. */
    private ResponseEntity<?> action(String operation, String idempotencyKey, StaffActionRequest request,
                                     HttpServletRequest http, Action action) {
        CurrentUser user = currentUser.require();
        Long version = request == null ? null : request.version();
        String hash = hasher.hash(operation, http.getRequestURI(), String.valueOf(version));
        return idempotency.execute(user.userId(), idempotencyKey, operation, hash,
                () -> ResponseEntity.ok(action.run(user, version)));
    }
}
