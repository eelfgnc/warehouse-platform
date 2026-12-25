package com.wfp.activity.audit;

import com.wfp.activity.audit.dto.SellerAuditEntryResponse;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-ACTIVITY-002. A seller sees the entries with their own seller ID whose action is on the configured allowlist
 * (BR-1). The list is applied when reading, so a changed configuration also covers old entries (BR-2).
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class SellerAuditQueryService {

    private final AuditEntryQueryRepository entries;
    private final AuditProperties properties;

    /** {@code sellerId} comes from the token only. */
    Page<SellerAuditEntryResponse> list(UUID sellerId, AuditEntryQueryRepository.SellerFilter filter, Pageable page) {
        var visible = properties.sellerVisibleActions();
        Sort.Order order = page.getSort().getOrderFor("occurredAt");
        var found = entries.findForSeller(sellerId, visible, filter, order != null && order.isAscending(),
                page.getPageSize(), page.getOffset());
        return PageableExecutionUtils.getPage(found, page, () -> entries.countForSeller(sellerId, visible, filter));
    }
}
