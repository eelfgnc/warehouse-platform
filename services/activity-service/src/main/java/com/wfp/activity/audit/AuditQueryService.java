package com.wfp.activity.audit;

import com.wfp.activity.audit.dto.AuditEntryResponse;
import com.wfp.activity.common.error.ApiException;
import com.wfp.activity.common.security.CurrentUser;
import com.wfp.activity.common.security.WarehouseScope;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-ACTIVITY-003. Admins see every entry; managers the entries of their warehouses and those without a warehouse,
 * and nothing at all with an empty {@code warehouse_ids} claim (BR-1, BR-2, A1).
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class AuditQueryService {

    private final AuditEntryQueryRepository entries;

    Page<AuditEntryResponse> list(CurrentUser user, AuditEntryQueryRepository.Filter filter, Pageable page) {
        WarehouseScope scope = user.warehouseScope();
        // a warehouse outside the scope is an empty page, not an error (A2)
        if (scope.isNone() || (filter.warehouseId() != null && !scope.canAccess(filter.warehouseId()))) {
            return new PageImpl<>(List.of(), page, 0);
        }
        Sort.Order order = page.getSort().getOrderFor("occurredAt");
        var found = entries.find(filter, scope, order != null && order.isAscending(), page.getPageSize(),
                page.getOffset());
        // the count is skipped when the page itself shows the total (a first or last page that is not full)
        return PageableExecutionUtils.getPage(found, page, () -> entries.count(filter, scope));
    }

    /** An entry outside the scope is {@code 404}, like an unknown one (E1). */
    AuditEntryResponse get(CurrentUser user, UUID id) {
        return entries.findById(id, user.warehouseScope())
                .orElseThrow(() -> ApiException.notFound("Audit entry " + id + " was not found."));
    }
}
