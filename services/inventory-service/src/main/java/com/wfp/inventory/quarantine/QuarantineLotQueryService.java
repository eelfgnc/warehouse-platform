package com.wfp.inventory.quarantine;

import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.security.SellerFilter;
import com.wfp.inventory.common.security.WarehouseScope;
import com.wfp.inventory.common.web.SortParameter;
import com.wfp.inventory.quarantine.dto.QuarantineLotDetailResponse;
import com.wfp.inventory.quarantine.dto.QuarantineLotResponse;
import com.wfp.inventory.quarantine.dto.StaffQuarantineLotDetailResponse;
import com.wfp.inventory.quarantine.dto.StaffQuarantineLotResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** UC-INVENTORY-005, seller and staff views. Reads take no locks and are not audited. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class QuarantineLotQueryService {

    private static final Map<String, String> SORT = Map.of("createdAt", "q.created_at");

    private final QuarantineLotQueryRepository queries;

    static String orderBy(String[] sort) {
        return SortParameter.orderBy(sort, SORT, "q.created_at DESC", "q.id");
    }

    @Transactional(readOnly = true)
    public Page<QuarantineLotResponse> list(CurrentUser user, String sellerId, UUID productId,
                                            List<LotStatus> statuses, String[] sort, int page, int size) {
        var filter = new QuarantineLotQueryRepository.Filter(SellerFilter.of(user, sellerId), productId, statuses,
                null, WarehouseScope.UNRESTRICTED);
        return queries.search(filter, orderBy(sort), page, size);
    }

    /** E3: an unknown lot and another seller's lot are the same {@code 404}. */
    @Transactional(readOnly = true)
    public QuarantineLotDetailResponse get(CurrentUser user, UUID lotId) {
        return queries.find(SellerFilter.of(user, null), lotId).orElseThrow(QuarantineLotQueryService::notFound);
    }

    @Transactional(readOnly = true)
    public Page<StaffQuarantineLotResponse> listForStaff(CurrentUser user, UUID sellerId, UUID warehouseId,
                                                         List<LotStatus> statuses, String[] sort, int page,
                                                         int size) {
        var filter = new QuarantineLotQueryRepository.Filter(sellerId, null, statuses, warehouseId,
                user.warehouseScope());
        return queries.searchForStaff(filter, orderBy(sort), page, size);
    }

    /** E3: an unknown lot and a lot outside the caller's warehouses are the same {@code 404}. */
    @Transactional(readOnly = true)
    public StaffQuarantineLotDetailResponse getForStaff(CurrentUser user, UUID lotId) {
        return queries.findForStaff(user.warehouseScope(), lotId).orElseThrow(QuarantineLotQueryService::notFound);
    }

    private static ApiException notFound() {
        return ApiException.notFound("Quarantine lot not found.");
    }
}
