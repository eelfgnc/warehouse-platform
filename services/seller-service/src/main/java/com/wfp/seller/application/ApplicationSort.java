package com.wfp.seller.application;

import com.wfp.seller.common.error.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The sort whitelist of UC-SELLER-003: {@code submittedAt}, {@code companyName}. */
record ApplicationSort(List<Order> orders) {

    record Order(String field, boolean ascending) {
    }

    private static final Set<String> FIELDS = Set.of("submittedAt", "companyName");

    static final ApplicationSort DEFAULT = new ApplicationSort(List.of(new Order("submittedAt", false)));

    /** Parses repeated {@code sort=<field>[,<asc|desc>]} values; anything else is {@code 400 VALIDATION_FAILED}. */
    static ApplicationSort parse(List<String> values) {
        if (values == null || values.isEmpty()) {
            return DEFAULT;
        }
        List<Order> orders = new ArrayList<>();
        for (String value : values) {
            String[] parts = value.split(",", -1);
            String field = parts[0].strip();
            if (parts.length > 2 || !FIELDS.contains(field)) {
                throw ApiException.invalidParameter("sort", "INVALID_SORT",
                        "sort field must be one of submittedAt, companyName");
            }
            String direction = parts.length == 2 ? parts[1].strip().toLowerCase(Locale.ROOT) : "asc";
            if (!direction.equals("asc") && !direction.equals("desc")) {
                throw ApiException.invalidParameter("sort", "INVALID_SORT", "sort direction must be asc or desc");
            }
            orders.add(new Order(field, direction.equals("asc")));
        }
        return new ApplicationSort(List.copyOf(orders));
    }
}
