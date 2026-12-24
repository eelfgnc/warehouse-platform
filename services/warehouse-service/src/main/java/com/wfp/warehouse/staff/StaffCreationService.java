package com.wfp.warehouse.staff;

import com.wfp.warehouse.common.audit.AuditEventPublisher;
import com.wfp.warehouse.common.error.ApiException;
import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.WarehouseScope;
import com.wfp.warehouse.common.util.Ids;
import com.wfp.warehouse.staff.StaffIdentityProvider.IdentityProviderException;
import com.wfp.warehouse.staff.dto.CreateStaffMemberRequest;
import com.wfp.warehouse.staff.dto.StaffMemberCreatedResponse;
import com.wfp.warehouse.staff.dto.StaffPasswordResetResponse;
import com.wfp.warehouse.warehouse.WarehouseService;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The operations that call Keycloak while the Admin waits and hand out a temporary password: the creation
 * (UC-WAREHOUSE-010: the record first, then Keycloak, then activation, ADR-0017 B2), its retry (UC-WAREHOUSE-016,
 * which for a linked member only queues the sync again) and the password reset (UC-WAREHOUSE-015). No database
 * transaction is open during the Keycloak calls. The temporary password only travels to Keycloak and into the answer.
 *
 * <p>A creation and its retry hold a lease on the sync job while they talk to Keycloak.
 */
@Service
@Slf4j
class StaffCreationService {

    private final StaffRepository staff;
    private final WarehouseService warehouses;
    private final StaffIdentityProvider identityProvider;
    private final TemporaryPasswords passwords;
    private final StaffSyncProperties sync;
    private final AuditEventPublisher audit;
    private final Clock clock;
    private final TransactionTemplate transaction;

    StaffCreationService(StaffRepository staff, WarehouseService warehouses, StaffIdentityProvider identityProvider,
                         TemporaryPasswords passwords, StaffSyncProperties sync, AuditEventPublisher audit,
                         Clock clock,
                         PlatformTransactionManager transactionManager) {
        this.staff = staff;
        this.warehouses = warehouses;
        this.identityProvider = identityProvider;
        this.passwords = passwords;
        this.sync = sync;
        this.audit = audit;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** A leased creation: what Keycloak has to get, the revision it was read at and the lease to give back. */
    private record Attempt(StaffIdentityProvider.Account account, long revision, Instant leaseUntil) {
    }

    /**
     * @param onActivated runs in the activating transaction with the answer <em>without</em> the password, to store it
     *                    for an idempotent replay
     */
    StaffMemberCreatedResponse create(CurrentUser user, CreateStaffMemberRequest request,
                                      Consumer<StaffMemberCreatedResponse> onActivated) {
        UUID id = Ids.newId();
        Attempt attempt = transaction.execute(status -> record(user, id, request));
        return provisionAndActivate(user, attempt, onActivated);
    }

    /**
     * UC-WAREHOUSE-016. An unlinked {@code PROVISIONING} member is created again with its current data and gets a new
     * password. A linked member, in any state, gets its sync job queued again and no password.
     *
     * @param onDone runs in the last transaction with the answer without the password
     */
    StaffMemberCreatedResponse retry(CurrentUser user, UUID id, Consumer<StaffMemberCreatedResponse> onDone) {
        record Claim(Attempt attempt, StaffMemberCreatedResponse repaired) {
        }
        Claim claim = transaction.execute(status -> {
            staff.lockNames(); // before the row lock: the data read here takes a username and an e-mail address
            StaffRecord member = lock(id);
            if (member.keycloakUserId() != null) {
                return new Claim(null, repair(id, onDone));
            }
            if (member.status() != StaffStatus.PROVISIONING) {
                throw ApiException.conflict("INVALID_STATE_TRANSITION",
                        "An inactive staff member without an account has to be reactivated first.");
            }
            Instant now = now();
            if (staff.creationRunning(id, now)) {
                throw ApiException.conflict("CONCURRENT_MODIFICATION",
                        "The account is being created. Try again in a moment.");
            }
            Instant leaseUntil = now.plus(sync.lease());
            staff.claimCreation(id, leaseUntil, now);
            var account = new StaffIdentityProvider.Account(id, member.username(), member.firstName(),
                    member.lastName(), member.email(), member.role(), member.warehouseIds());
            return new Claim(new Attempt(account, staff.desiredRevision(id), leaseUntil), null);
        });
        return claim.repaired() != null ? claim.repaired() : provisionAndActivate(user, claim.attempt(), onDone);
    }

    /**
     * UC-WAREHOUSE-015. Nothing is locked while Keycloak is called: a reset changes no local data, and a deactivation
     * meanwhile still disables the account.
     *
     * @param onReset runs in the auditing transaction with the answer without the password
     */
    StaffPasswordResetResponse resetPassword(UUID id, Consumer<StaffPasswordResetResponse> onReset) {
        StaffRecord member = staff.findById(id).orElseThrow(() -> notFound(id));
        if (member.keycloakUserId() == null) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION",
                    "The staff member has no account yet. Retry the provisioning instead.");
        }
        if (member.status() == StaffStatus.INACTIVE) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "The staff member is inactive.");
        }

        String password = passwords.next();
        try {
            identityProvider.resetPassword(member.keycloakUserId(), id, password);
        } catch (IdentityProviderException e) {
            throw resetFailed(id, e.getMessage());
        } catch (RuntimeException e) {
            // the message of an unexpected exception is not trusted to be free of the request
            throw resetFailed(id, e.getClass().getSimpleName());
        }

        transaction.executeWithoutResult(status -> {
            record("STAFF_PASSWORD_RESET", member, Map.of());
            onReset.accept(new StaffPasswordResetResponse(id, null));
        });
        return new StaffPasswordResetResponse(id, password);
    }

    private ApiException resetFailed(UUID id, String reason) {
        log.warn("Password reset of staff member {} failed: {}", id, reason);
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, IdentityProviderException.UNAVAILABLE,
                "The password could not be reset in the identity provider. Try again.");
    }

    private Attempt record(CurrentUser user, UUID id, CreateStaffMemberRequest request) {
        for (UUID warehouseId : request.warehouseIds()) {
            warehouses.requireActive(WarehouseScope.UNRESTRICTED, warehouseId);
        }
        staff.lockNames();
        if (staff.usernameExists(request.username())) {
            throw ApiException.conflict("USERNAME_TAKEN", "The username is already in use.");
        }
        if (staff.emailExists(request.email())) {
            throw ApiException.conflict("EMAIL_TAKEN", "The e-mail address is already in use.");
        }
        Instant now = now();
        Instant leaseUntil = now.plus(sync.lease());
        staff.insert(id, request, user.userId(), now, leaseUntil);
        var account = new StaffIdentityProvider.Account(id, request.username(), request.firstName(),
                request.lastName(), request.email(), request.role(), request.warehouseIds());
        return new Attempt(account, StaffRepository.FIRST_REVISION, leaseUntil);
    }

    /** The sync job of a linked member is pushed again by the worker (BR-3); every such retry is audited (TL-19). */
    private StaffMemberCreatedResponse repair(UUID id, Consumer<StaffMemberCreatedResponse> onDone) {
        staff.lockJob(id); // the worker records its result without the lock of the member
        StaffRecord before = staff.findById(id).orElseThrow();
        staff.requeueSync(id, now());
        record("STAFF_PROVISIONING_RETRIED", before, Map.of("previousSyncStatus", before.syncStatus().name()));
        var response = response(staff.findById(id).orElseThrow());
        onDone.accept(response);
        return response;
    }

    private StaffMemberCreatedResponse provisionAndActivate(CurrentUser user, Attempt attempt,
                                                            Consumer<StaffMemberCreatedResponse> onActivated) {
        String password = passwords.next();
        UUID keycloakUserId = provision(attempt, password);

        StaffMemberCreatedResponse stored = transaction.execute(
                status -> activate(user, attempt, keycloakUserId, onActivated));
        return stored.withPassword(password);
    }

    private UUID provision(Attempt attempt, String password) {
        try {
            return identityProvider.provision(attempt.account(), password);
        } catch (IdentityProviderException e) {
            throw failed(attempt, e.code(), e.getMessage());
        } catch (RuntimeException e) {
            // the message of an unexpected exception is not trusted to be free of the request
            throw failed(attempt, IdentityProviderException.UNAVAILABLE, e.getClass().getSimpleName());
        }
    }

    /** The record stays {@code PROVISIONING}; the reason is kept for the admin (E6 to E8). */
    private ApiException failed(Attempt attempt, String code, String reason) {
        UUID id = attempt.account().staffMemberId();
        log.warn("Provisioning of staff member {} failed: {} {}", id, code, reason);
        transaction.executeWithoutResult(
                status -> staff.recordFailure(id, attempt.leaseUntil(), code, reason, now()));
        return switch (code) {
            case IdentityProviderException.USERNAME_TAKEN ->
                    ApiException.conflict(code, "The username is already in use.");
            case IdentityProviderException.EMAIL_TAKEN ->
                    ApiException.conflict(code, "The e-mail address is already in use.");
            default -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE, IdentityProviderException.UNAVAILABLE,
                    "The account could not be created in the identity provider. The staff member stays in "
                            + "PROVISIONING.");
        };
    }

    private StaffMemberCreatedResponse activate(CurrentUser user, Attempt attempt, UUID keycloakUserId,
                                                Consumer<StaffMemberCreatedResponse> onActivated) {
        UUID id = attempt.account().staffMemberId();
        lock(id);
        // Keycloak took longer than the lease and somebody else has retried meanwhile
        if (!staff.lockJob(id).map(job -> attempt.leaseUntil().equals(job.leaseUntil())).orElse(false)) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The provisioning was retried in the meantime. Reload the staff member.");
        }
        staff.activate(id, keycloakUserId, attempt.revision(), user.userId(), now());
        StaffRecord record = staff.findById(id).orElseThrow();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("username", record.username());
        details.put("role", record.role().name());
        details.put("warehouseIds", record.warehouseIds().stream().map(UUID::toString).toList());
        record("STAFF_MEMBER_CREATED", record, details);

        var response = response(record);
        onActivated.accept(response);
        return response;
    }

    private StaffRecord lock(UUID id) {
        if (!staff.lock(id)) {
            throw notFound(id);
        }
        return staff.findById(id).orElseThrow();
    }

    private static ApiException notFound(UUID id) {
        return ApiException.notFound("Staff member " + id + " was not found.");
    }

    /** {@code warehouseId} is set when the member belongs to exactly one warehouse. */
    private void record(String action, StaffRecord member, Map<String, Object> details) {
        audit.record(action, "STAFF_MEMBER", member.id(), null,
                member.warehouseIds().size() == 1 ? member.warehouseIds().getFirst() : null, details);
    }

    private static StaffMemberCreatedResponse response(StaffRecord member) {
        return new StaffMemberCreatedResponse(member.id(), member.username(), member.firstName(), member.lastName(),
                member.email(), member.role(), member.warehouseIds(), member.status(), member.syncStatus(),
                member.version(), null);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
