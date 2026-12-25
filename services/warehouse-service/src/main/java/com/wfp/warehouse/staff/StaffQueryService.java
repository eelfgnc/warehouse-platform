package com.wfp.warehouse.staff;

import com.wfp.warehouse.common.error.ApiException;
import com.wfp.warehouse.common.security.CurrentUser;
import com.wfp.warehouse.common.security.WarehouseScope;
import com.wfp.warehouse.staff.dto.OwnStaffProfileResponse;
import com.wfp.warehouse.staff.dto.StaffMemberResponse;
import com.wfp.warehouse.staff.dto.StaffMemberSummaryResponse;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** UC-WAREHOUSE-011. */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StaffQueryService {

    private final StaffRepository staff;
    private final CallerWarehouseScope callerScope;

    Page<StaffMemberSummaryResponse> list(CurrentUser user, Collection<StaffRole> roles,
                                          Collection<StaffStatus> statuses, UUID warehouseId, String q,
                                          Collection<UUID> userIds, int page, int size, Sort sort) {
        WarehouseScope scope = callerScope.of(user);
        var request = PageRequest.of(page, size, sort);
        if (scope.isNone() || (warehouseId != null && !scope.canAccess(warehouseId))) {
            return new PageImpl<>(List.of(), request, 0);
        }
        var filter = new StaffRepository.Filter(roles, statuses, warehouseId, q, userIds,
                scope.isUnrestricted() ? null : scope.warehouseIds());
        return staff.find(filter, request).map(r -> new StaffMemberSummaryResponse(r.id(), r.username(),
                r.firstName(), r.lastName(), r.email(), r.role(), r.status(), visible(scope, r.warehouseIds()),
                r.syncStatus(), r.keycloakUserId()));
    }

    /** A member of other warehouses only is {@code 404}, never {@code 403} (E1). */
    StaffMemberResponse get(CurrentUser user, UUID id) {
        WarehouseScope scope = callerScope.of(user);
        StaffRecord r = staff.findById(id)
                .filter(found -> scope.isUnrestricted() || found.warehouseIds().stream().anyMatch(scope::canAccess))
                .orElseThrow(() -> ApiException.notFound("Staff member " + id + " was not found."));
        return detail(r, scope, user.isAdmin());
    }

    /** The sync error fields are for admins only (TL-19). */
    static StaffMemberResponse detail(StaffRecord r, WarehouseScope scope, boolean admin) {
        return new StaffMemberResponse(r.id(), r.username(), r.firstName(), r.lastName(), r.email(), r.role(),
                r.status(), visible(scope, r.warehouseIds()), r.syncStatus(), r.keycloakUserId(), r.activatedAt(),
                r.deactivatedAt(), r.createdAt(), r.updatedAt(), r.version(), r.lastSyncedAt(),
                admin ? r.lastErrorCode() : null, admin ? r.lastErrorMessage() : null, admin ? r.attempts() : null);
    }

    /** The caller's own record. An inactive member has no warehouses (TL-11). */
    OwnStaffProfileResponse me(CurrentUser user) {
        StaffRecord r = staff.findByKeycloakUserId(user.userId())
                .orElseThrow(() -> ApiException.notFound("You have no staff record."));
        return new OwnStaffProfileResponse(r.id(), r.username(), r.firstName(), r.lastName(), r.email(), r.role(),
                r.status(), r.status() == StaffStatus.ACTIVE ? staff.warehousesOf(r.id()) : List.of());
    }

    private static List<UUID> visible(WarehouseScope scope, List<UUID> warehouseIds) {
        return scope.isUnrestricted() ? warehouseIds : warehouseIds.stream().filter(scope::canAccess).toList();
    }
}
