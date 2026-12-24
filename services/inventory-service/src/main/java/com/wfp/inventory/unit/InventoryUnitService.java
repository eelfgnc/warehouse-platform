package com.wfp.inventory.unit;

import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.security.SellerFilter;
import com.wfp.inventory.common.web.SortParameter;
import com.wfp.inventory.unit.dto.UnitDetailResponse;
import com.wfp.inventory.unit.dto.UnitResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** UC-INVENTORY-002. Reads take no locks and are not audited. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class InventoryUnitService {

    private static final int MAX_BARCODE = 20;
    private static final Map<String, String> SORT = Map.of(
            "createdAt", "u.created_at",
            "updatedAt", "u.updated_at",
            "barcode", "u.barcode");

    private final InventoryUnitQueryRepository queries;

    static String orderBy(String[] sort) {
        return SortParameter.orderBy(sort, SORT, "u.created_at DESC", "u.id");
    }

    @Transactional(readOnly = true)
    public Page<UnitResponse> list(CurrentUser user, String sellerId, UUID productId, List<UnitStatus> statuses,
                                   String barcode, String[] sort, int page, int size) {
        // TL-14: exact after trimming
        String exact = barcode == null || barcode.isBlank() ? null : barcode.strip();
        if (exact != null && exact.length() > MAX_BARCODE) {
            throw ApiException.invalidParameter("barcode", "SIZE", "must be at most 20 characters");
        }
        var filter = new InventoryUnitQueryRepository.Filter(SellerFilter.of(user, sellerId), productId, statuses,
                exact);
        return queries.search(filter, orderBy(sort), page, size);
    }

    /** E3: an unknown unit and another seller's unit are the same {@code 404}. */
    @Transactional(readOnly = true)
    public UnitDetailResponse get(CurrentUser user, UUID unitId) {
        UnitResponse unit = queries.find(SellerFilter.of(user, null), unitId)
                .orElseThrow(() -> ApiException.notFound("Unit not found."));
        return new UnitDetailResponse(unit.unitId(), unit.barcode(), unit.manufacturerSerial(), unit.productId(),
                unit.sku(), unit.status(), unit.updatedAt(), queries.history(unit.unitId()));
    }
}
