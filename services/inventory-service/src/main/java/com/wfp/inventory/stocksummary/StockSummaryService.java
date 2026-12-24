package com.wfp.inventory.stocksummary;

import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.security.SellerFilter;
import com.wfp.inventory.common.web.SortParameter;
import com.wfp.inventory.stocksummary.dto.StockSummaryResponse;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** UC-INVENTORY-001, list and one product. Reads take no locks and are not audited. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockSummaryService {

    // "createdAt" is when inventory first knew the product (BR-7); a product without totals row sorts as the oldest
    private static final String CREATED_AT = "coalesce(s.created_at, '-infinity')";
    private static final Map<String, String> SORT = Map.of(
            "createdAt", CREATED_AT,
            "sku", "lower(p.sku)",
            "name", "p.name",
            "available", "coalesce(s.available, 0)");

    private final StockSummaryQueryRepository queries;

    static String orderBy(String[] sort) {
        return SortParameter.orderBy(sort, SORT, CREATED_AT + " DESC", "p.product_id");
    }

    @Transactional(readOnly = true)
    public Page<StockSummaryResponse> list(CurrentUser user, String sellerId, UUID productId, Boolean lowStock,
                                           String search, String[] sort, int page, int size) {
        var filter = new StockSummaryQueryRepository.Filter(SellerFilter.of(user, sellerId), productId, lowStock,
                search == null || search.isBlank() ? null : search.strip());
        return queries.search(filter, orderBy(sort), page, size);
    }

    /** E3: an unknown product and another seller's product are the same {@code 404}. */
    @Transactional(readOnly = true)
    public StockSummaryResponse get(CurrentUser user, UUID productId) {
        return queries.find(SellerFilter.of(user, null), productId)
                .orElseThrow(() -> ApiException.notFound("Product not found."));
    }
}
