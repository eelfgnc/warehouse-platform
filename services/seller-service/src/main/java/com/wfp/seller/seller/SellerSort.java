package com.wfp.seller.seller;

import com.wfp.seller.common.error.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Sort;

/** The sort whitelist of UC-SELLER-007: {@code companyName} (any case) and {@code createdAt}. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class SellerSort {

    private static final Sort.Order BY_NAME = Sort.Order.asc("companyName").ignoreCase();

    /** Parses repeated {@code sort=<field>[,<asc|desc>]} values; anything else is {@code 400 VALIDATION_FAILED}. */
    static Sort parse(String[] values) {
        List<Sort.Order> orders = new ArrayList<>();
        for (String value : values == null ? new String[0] : values) {
            String[] parts = value.split(",", -1);
            Sort.Order order = switch (parts[0].strip()) {
                case "companyName" -> BY_NAME;
                case "createdAt" -> Sort.Order.asc("createdAt");
                default -> throw invalid("sort field must be one of companyName, createdAt");
            };
            String direction = parts.length == 1 ? "asc" : parts[1].strip().toLowerCase(Locale.ROOT);
            if (parts.length > 2 || !(direction.equals("asc") || direction.equals("desc"))) {
                throw invalid("sort direction must be asc or desc");
            }
            orders.add(order.with(Sort.Direction.fromString(direction)));
        }
        if (orders.isEmpty()) {
            orders.add(BY_NAME);
        }
        orders.add(Sort.Order.asc("id")); // final tie-breaker: stable paging
        return Sort.by(orders);
    }

    private static ApiException invalid(String message) {
        return ApiException.invalidParameter("sort", "INVALID_SORT", message);
    }
}
