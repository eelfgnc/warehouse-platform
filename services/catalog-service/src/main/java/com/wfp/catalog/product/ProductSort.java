package com.wfp.catalog.product;

import com.wfp.catalog.common.error.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The sort whitelist of UC-CATALOG-002: {@code sku}, {@code name}, {@code createdAt}, {@code updatedAt}. */
public record ProductSort(List<Order> orders) {

    public record Order(String field, boolean ascending) {
    }

    private static final Set<String> FIELDS = Set.of("sku", "name", "createdAt", "updatedAt");

    public static final ProductSort DEFAULT = new ProductSort(List.of(new Order("createdAt", false)));

    /** Parses repeated {@code sort=<field>[,<asc|desc>]} values; anything else is {@code 400 VALIDATION_FAILED}. */
    public static ProductSort parse(List<String> values) {
        if (values == null || values.isEmpty()) {
            return DEFAULT;
        }
        List<Order> orders = new ArrayList<>();
        for (String value : values) {
            String[] parts = value.split(",", -1);
            String field = parts[0].trim();
            if (parts.length > 2 || !FIELDS.contains(field)) {
                throw ApiException.invalidParameter("sort", "INVALID_SORT",
                        "sort field must be one of sku, name, createdAt, updatedAt");
            }
            String direction = parts.length == 2 ? parts[1].trim().toLowerCase(Locale.ROOT) : "asc";
            if (!direction.equals("asc") && !direction.equals("desc")) {
                throw ApiException.invalidParameter("sort", "INVALID_SORT", "sort direction must be asc or desc");
            }
            orders.add(new Order(field, direction.equals("asc")));
        }
        return new ProductSort(List.copyOf(orders));
    }
}
