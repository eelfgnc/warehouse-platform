package com.wfp.warehouse.staff;

import com.wfp.warehouse.common.audit.AuditEventPublisher;
import com.wfp.warehouse.common.error.ApiException;
import com.wfp.warehouse.common.error.FieldViolation;
import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.WarehouseScope;
import com.wfp.warehouse.staff.dto.ReplaceStaffWarehousesRequest;
import com.wfp.warehouse.staff.dto.StaffMemberResponse;
import com.wfp.warehouse.staff.dto.UpdateStaffMemberRequest;
import com.wfp.warehouse.warehouse.WarehouseService;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-WAREHOUSE-012 to 014, admin only. Each change locks the member, writes it, queues the Keycloak sync and records
 * the audit entry in one transaction. The tasks are moved after the commit, by the listener of the published event
 * (lock order of the assignment engine).
 */
@Service
@Transactional
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StaffChangeService {

    private final StaffRepository staff;
    private final WarehouseService warehouses;
    private final AuditEventPublisher audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** UC-WAREHOUSE-012. A request that changes nothing writes nothing (TL-7). */
    StaffMemberResponse update(CurrentUser user, UUID id, UpdateStaffMemberRequest request) {
        staff.lockNames(); // before the row lock, always in this order
        StaffRecord before = lock(id, request.version());
        Instant now = now();

        Map<String, Object> changes = new LinkedHashMap<>();
        addChange(changes, "username", before.username(), request.username());
        addChange(changes, "firstName", before.firstName(), request.firstName());
        addChange(changes, "lastName", before.lastName(), request.lastName());
        addChange(changes, "email", before.email(), request.email());
        boolean roleChanged = before.role() != request.role();
        if (changes.isEmpty() && !roleChanged) {
            return response(before);
        }
        if (changes.containsKey("username")) {
            requireUsernameChangeable(before, request.username(), now);
        }
        if (changes.containsKey("email") && staff.emailExists(request.email())) {
            throw ApiException.conflict("EMAIL_TAKEN", "The e-mail address is already in use.");
        }
        staff.update(id, request.username(), request.firstName(), request.lastName(), request.email(),
                request.role(), user.userId(), now);
        staff.queueSync(id, false, now);
        if (!changes.isEmpty()) {
            record("STAFF_MEMBER_UPDATED", before, changes);
        }
        if (roleChanged) {
            record("STAFF_ROLE_CHANGED", before,
                    Map.of("previousRole", before.role().name(), "newRole", request.role().name()));
            if (before.status() == StaffStatus.ACTIVE && request.role() == StaffRole.WAREHOUSE_WORKER) {
                events.publishEvent(new StaffBecameAvailable(before.warehouseIds()));
            }
        }
        return response(id);
    }

    private void requireUsernameChangeable(StaffRecord member, String username, Instant now) {
        if (member.keycloakUserId() != null) {
            String message = "cannot be changed once the account exists";
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.",
                    List.of(new FieldViolation("username", "IMMUTABLE", message)));
        }
        // the account is being created with the old name right now
        if (staff.creationRunning(member.id(), now)) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The account is being created. Try again in a moment.");
        }
        if (staff.usernameExists(username)) {
            throw ApiException.conflict("USERNAME_TAKEN", "The username is already in use.");
        }
    }

    /** UC-WAREHOUSE-013: the set is replaced. Only added warehouses have to exist and be active. */
    StaffMemberResponse replaceWarehouses(CurrentUser user, UUID id, ReplaceStaffWarehousesRequest request) {
        StaffRecord before = lock(id, request.version());
        Set<UUID> added = new LinkedHashSet<>(request.warehouseIds());
        before.warehouseIds().forEach(added::remove);
        Set<UUID> removed = new LinkedHashSet<>(before.warehouseIds());
        request.warehouseIds().forEach(removed::remove);
        if (added.isEmpty() && removed.isEmpty()) {
            return response(before);
        }
        added.forEach(warehouseId -> warehouses.requireActive(WarehouseScope.UNRESTRICTED, warehouseId));

        Instant now = now();
        staff.removeMemberships(id, removed);
        staff.addMemberships(id, added, user.userId(), now);
        staff.touch(id, user.userId(), now);
        staff.queueSync(id, false, now);
        StaffRecord after = staff.findById(id).orElseThrow();
        record("STAFF_MEMBERSHIP_CHANGED", after, Map.of("previousWarehouseIds", strings(before.warehouseIds()),
                "newWarehouseIds", strings(after.warehouseIds())));
        events.publishEvent(new StaffMembershipChanged(id, added, removed));
        return response(after);
    }

    /** UC-WAREHOUSE-014. From the commit on the member has no scope here (TL-11). */
    StaffMemberResponse deactivate(CurrentUser user, UUID id, Long expectedVersion) {
        StaffRecord member = lock(id, expectedVersion);
        if (member.status() == StaffStatus.INACTIVE) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "The staff member is already inactive.");
        }
        Instant now = now();
        // not during the first creation: there the sync worker disables the new account afterwards
        if (staff.retryRunning(id, now)) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The account is being created. Try again in a moment.");
        }
        staff.deactivate(id, user.userId(), now);
        if (member.keycloakUserId() != null) {
            staff.queueSync(id, true, now);
        }
        record("STAFF_MEMBER_DEACTIVATED", member, Map.of());
        events.publishEvent(new StaffDeactivated(id));
        return response(id);
    }

    /** UC-WAREHOUSE-014. A member that never got an account goes back to {@code PROVISIONING}. */
    StaffMemberResponse reactivate(CurrentUser user, UUID id, Long expectedVersion) {
        StaffRecord member = lock(id, expectedVersion);
        if (member.status() != StaffStatus.INACTIVE) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "The staff member is not inactive.");
        }
        Instant now = now();
        boolean linked = member.keycloakUserId() != null;
        staff.reactivate(id, linked ? StaffStatus.ACTIVE : StaffStatus.PROVISIONING, user.userId(), now);
        if (linked) {
            staff.queueSync(id, true, now);
        }
        record("STAFF_MEMBER_REACTIVATED", member, Map.of());
        // a member without an account goes back to PROVISIONING and is no candidate yet
        if (linked && member.role() == StaffRole.WAREHOUSE_WORKER) {
            events.publishEvent(new StaffBecameAvailable(member.warehouseIds()));
        }
        return response(id);
    }

    /** Locks the member and compares the version first (TL-6: a mismatch is always this error). */
    private StaffRecord lock(UUID id, Long expectedVersion) {
        if (!staff.lock(id)) {
            throw ApiException.notFound("Staff member " + id + " was not found.");
        }
        StaffRecord member = staff.findById(id).orElseThrow();
        if (expectedVersion != null && member.version() != expectedVersion) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The staff member was changed in the meantime. Reload it and try again.");
        }
        return member;
    }

    private StaffMemberResponse response(UUID id) {
        return response(staff.findById(id).orElseThrow());
    }

    private static StaffMemberResponse response(StaffRecord member) {
        return StaffQueryService.detail(member, WarehouseScope.UNRESTRICTED, true);
    }

    /** {@code warehouseId} is set when the member belongs to exactly one warehouse. */
    private void record(String action, StaffRecord member, Map<String, Object> details) {
        audit.record(action, "STAFF_MEMBER", member.id(), null,
                member.warehouseIds().size() == 1 ? member.warehouseIds().getFirst() : null, details);
    }

    private static void addChange(Map<String, Object> changes, String field, String oldValue, String newValue) {
        if (!oldValue.equals(newValue)) {
            changes.put(field, Map.of("old", oldValue, "new", newValue));
        }
    }

    private static List<String> strings(List<UUID> ids) {
        return ids.stream().map(UUID::toString).toList();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
