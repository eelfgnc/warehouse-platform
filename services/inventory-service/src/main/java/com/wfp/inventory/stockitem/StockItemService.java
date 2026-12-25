package com.wfp.inventory.stockitem;

import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.web.SortParameter;
import com.wfp.inventory.stockitem.dto.StockItemResponse;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** UC-INVENTORY-003, stock items. Reads take no locks and are not audited. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockItemService {

    private static final Map<String, String> SORT = Map.of(
            "createdAt", "s.created_at",
            // an item that never moved sorts as the oldest
            "lastMovementAt", "coalesce(s.last_movement_at, '-infinity')",
            "sku", "lower(p.sku)");

    private final StockItemQueryRepository queries;

    static String orderBy(String[] sort) {
        return SortParameter.orderBy(sort, SORT, "s.created_at DESC", "s.id");
    }

    /** BR-1: the result is intersected with the caller's warehouses; a filter outside them finds nothing (A1). */
    @Transactional(readOnly = true)
    public Page<StockItemResponse> list(CurrentUser user, UUID warehouseId, UUID locationId, UUID productId,
                                        UUID sellerId, boolean includeEmpty, String[] sort, int page, int size) {
        var filter = new StockItemQueryRepository.Filter(warehouseId, locationId, productId, sellerId, includeEmpty,
                user.warehouseScope());
        return queries.search(filter, orderBy(sort), page, size);
    }
}
