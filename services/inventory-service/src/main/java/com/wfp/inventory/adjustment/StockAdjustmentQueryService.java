package com.wfp.inventory.adjustment;

import com.wfp.inventory.adjustment.dto.SellerAdjustmentResponse;
import com.wfp.inventory.adjustment.dto.StockAdjustmentDetailResponse;
import com.wfp.inventory.adjustment.dto.StockAdjustmentResponse;
import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.security.SellerFilter;
import com.wfp.inventory.common.web.SortParameter;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** UC-INVENTORY-010 (staff) and the correction history of UC-INVENTORY-001 (seller). Reads are not audited. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class StockAdjustmentQueryService {

    private static final Map<String, String> SORT = Map.of("createdAt", "a.created_at");
    // what PostgreSQL and the four-digit ISO-8601 years both can hold
    private static final Instant EARLIEST = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59Z");

    private final StockAdjustmentQueryRepository queries;
    private final StockAdjustmentRepository adjustments;

    @Transactional(readOnly = true)
    public Page<StockAdjustmentResponse> list(CurrentUser user, UUID warehouseId, UUID productId, UUID sellerId,
                                              AdjustmentReason reason, Instant createdFrom, Instant createdTo,
                                              String[] sort, int page, int size) {
        requireInRange("createdFrom", createdFrom);
        requireInRange("createdTo", createdTo);
        var filter = new StockAdjustmentQueryRepository.Filter(warehouseId, productId, sellerId, reason, createdFrom,
                createdTo, user.warehouseScope());
        return queries.search(filter, SortParameter.orderBy(sort, SORT, "a.created_at DESC", "a.id"), page, size);
    }

    /** E3: an unknown adjustment and one outside the caller's warehouses are the same {@code 404}. */
    @Transactional(readOnly = true)
    public StockAdjustmentDetailResponse get(CurrentUser user, UUID adjustmentId) {
        return queries.find(user.warehouseScope(), adjustmentId)
                .orElseThrow(() -> ApiException.notFound("Stock adjustment not found."));
    }

    /** E3: an unknown product and another seller's product are the same {@code 404}. */
    @Transactional(readOnly = true)
    public Page<SellerAdjustmentResponse> ofProduct(CurrentUser user, UUID productId, int page, int size) {
        UUID seller = SellerFilter.of(user, null);
        adjustments.product(productId)
                .filter(product -> seller == null || product.sellerId().equals(seller))
                .orElseThrow(() -> ApiException.notFound("Product not found."));
        return queries.ofProduct(seller, productId, page, size);
    }

    private static void requireInRange(String name, Instant value) {
        if (value != null && (value.isBefore(EARLIEST) || value.isAfter(LATEST))) {
            throw ApiException.invalidParameter(name, "INVALID_FORMAT", "has an invalid format");
        }
    }
}
