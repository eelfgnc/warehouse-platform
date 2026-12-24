package com.wfp.warehouse.staff;

import com.wfp.warehouse.common.audit.AuditEventPublisher;
import com.wfp.warehouse.common.error.ApiException;
import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.WarehouseScope;
import com.wfp.warehouse.common.util.Ids;
import com.wfp.warehouse.staff.StaffIdentityProvider.IdentityProviderException;
import com.wfp.warehouse.staff.dto.CreateStaffMemberRequest;
import com.wfp.warehouse.staff.dto.StaffMemberCreatedResponse;
import com.wfp.warehouse.warehouse.WarehouseService;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * UC-WAREHOUSE-010: the record first, then Keycloak, then activation (ADR-0017 B2). No database transaction is open
 * during the Keycloak calls. The temporary password only travels to Keycloak and into the answer.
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

    /**
     * @param onActivated runs in the activating transaction with the answer <em>without</em> the password, to store it
     *                    for an idempotent replay
     */
    StaffMemberCreatedResponse create(CurrentUser user, CreateStaffMemberRequest request,
                                      Consumer<StaffMemberCreatedResponse> onActivated) {
        UUID id = Ids.newId();
        transaction.executeWithoutResult(status -> record(user, id, request));

        String password = passwords.next();
        UUID keycloakUserId = provision(id, request, password);

        StaffMemberCreatedResponse stored = transaction.execute(status -> activate(user, id, keycloakUserId, onActivated));
        return new StaffMemberCreatedResponse(stored.id(), stored.username(), stored.firstName(), stored.lastName(),
                stored.email(), stored.role(), stored.warehouseIds(), stored.status(), stored.keycloakSyncStatus(),
                stored.version(), password);
    }

    private void record(CurrentUser user, UUID id, CreateStaffMemberRequest request) {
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
        staff.insert(id, request, user.userId(), now, now.plus(sync.lease()));
    }

    private UUID provision(UUID id, CreateStaffMemberRequest request, String password) {
        var account = new StaffIdentityProvider.Account(id, request.username(), request.firstName(),
                request.lastName(), request.email(), request.role(), request.warehouseIds());
        try {
            return identityProvider.provision(account, password);
        } catch (IdentityProviderException e) {
            throw failed(id, e.code(), e.getMessage());
        } catch (RuntimeException e) {
            // the message of an unexpected exception is not trusted to be free of the request
            throw failed(id, IdentityProviderException.UNAVAILABLE, e.getClass().getSimpleName());
        }
    }

    /** The record stays {@code PROVISIONING}; the reason is kept for the admin (E6 to E8). */
    private ApiException failed(UUID id, String code, String reason) {
        log.warn("Provisioning of staff member {} failed: {} {}", id, code, reason);
        transaction.executeWithoutResult(status -> staff.recordFailure(id, code, reason, now()));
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

    private StaffMemberCreatedResponse activate(CurrentUser user, UUID id, UUID keycloakUserId,
                                                Consumer<StaffMemberCreatedResponse> onActivated) {
        staff.lock(id);
        staff.activate(id, keycloakUserId, user.userId(), now());
        StaffRecord record = staff.findById(id).orElseThrow();
        List<UUID> warehouseIds = record.warehouseIds();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("username", record.username());
        details.put("role", record.role().name());
        details.put("warehouseIds", warehouseIds.stream().map(UUID::toString).toList());
        audit.record("STAFF_MEMBER_CREATED", "STAFF_MEMBER", id, null,
                warehouseIds.size() == 1 ? warehouseIds.getFirst() : null, details);

        var response = new StaffMemberCreatedResponse(id, record.username(), record.firstName(), record.lastName(),
                record.email(), record.role(), warehouseIds, record.status(), record.syncStatus(), record.version(),
                null);
        onActivated.accept(response);
        return response;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
