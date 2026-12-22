package com.wfp.warehouse.warehouse;

import com.wfp.warehouse.common.error.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.data.domain.Sort;

/** The sort whitelist of UC-WAREHOUSE-002: {@code code}, {@code name}, {@code createdAt}; {@code id} breaks ties. */
final class WarehouseSort {

    private static final Set<String> FIELDS = Set.of("code", "name", "createdAt");

    private WarehouseSort() {
    }

    /** Parses repeated {@code sort=<field>[,<asc|desc>]} values; anything else is {@code 400 VALIDATION_FAILED}. */
    static Sort parse(String[] values) {
        List<Sort.Order> orders = new ArrayList<>();
        for (String value : values == null ? new String[] {"createdAt,desc"} : values) {
            String[] parts = value.split(",", -1);
            String field = parts[0].trim();
            if (parts.length > 2 || !FIELDS.contains(field)) {
                throw ApiException.invalidParameter("sort", "INVALID_SORT",
                        "sort field must be one of code, name, createdAt");
            }
            switch (parts.length == 2 ? parts[1].trim().toLowerCase(Locale.ROOT) : "asc") {
                case "asc" -> orders.add(Sort.Order.asc(field));
                case "desc" -> orders.add(Sort.Order.desc(field));
                default -> throw ApiException.invalidParameter("sort", "INVALID_SORT",
                        "sort direction must be asc or desc");
            }
        }
        orders.add(Sort.Order.asc("id"));
        return Sort.by(orders);
    }
}
