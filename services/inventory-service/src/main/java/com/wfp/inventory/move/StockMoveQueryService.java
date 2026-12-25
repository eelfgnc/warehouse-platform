package com.wfp.inventory.move;

import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.web.InstantFilter;
import com.wfp.inventory.common.web.SortParameter;
import com.wfp.inventory.move.dto.StockMoveDetailResponse;
import com.wfp.inventory.move.dto.StockMoveResponse;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The staff views of moves (UC-INVENTORY-021). Reads are not audited. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockMoveQueryService {

    private static final Map<String, String> SORT = Map.of("createdAt", "m.created_at");

    private final StockMoveQueryRepository queries;

    @Transactional(readOnly = true)
    public Page<StockMoveResponse> list(CurrentUser user, UUID warehouseId, UUID productId, UUID locationId,
                                        Instant createdFrom, Instant createdTo, String[] sort, int page, int size) {
        InstantFilter.requireInRange("createdFrom", createdFrom);
        InstantFilter.requireInRange("createdTo", createdTo);
        var filter = new StockMoveQueryRepository.Filter(warehouseId, productId, locationId, createdFrom, createdTo,
                user.warehouseScope());
        return queries.search(filter, SortParameter.orderBy(sort, SORT, "m.created_at DESC", "m.id"), page, size);
    }

    /** An unknown move and one outside the caller's warehouses are the same {@code 404}. */
    @Transactional(readOnly = true)
    public StockMoveDetailResponse get(CurrentUser user, UUID moveId) {
        return queries.find(user.warehouseScope(), moveId)
                .orElseThrow(() -> ApiException.notFound("Stock move not found."));
    }
}
