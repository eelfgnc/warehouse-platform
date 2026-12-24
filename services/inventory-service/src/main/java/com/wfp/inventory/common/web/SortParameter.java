package com.wfp.inventory.common.web;

import com.wfp.inventory.common.error.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Turns repeated {@code sort=<field>[,<asc|desc>]} parameters into an {@code ORDER BY} list from a whitelist. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SortParameter {

    /**
     * @param values       the raw request values; Spring's own binding would split {@code "sku,asc"} at the comma
     * @param columns      allowed field name to SQL expression; only these expressions ever reach the statement
     * @param defaultOrder used when there is no {@code sort}
     * @param tieBreaker   unique column appended last, so that paging is stable
     * @throws ApiException {@code 400 VALIDATION_FAILED} for an unknown field or direction
     */
    public static String orderBy(String[] values, Map<String, String> columns, String defaultOrder, String tieBreaker) {
        if (values == null || values.length == 0) {
            return defaultOrder + ", " + tieBreaker;
        }
        List<String> orders = new ArrayList<>();
        for (String value : values) {
            String[] parts = value.split(",", -1);
            String column = columns.get(parts[0].strip());
            String direction = parts.length == 2 ? parts[1].strip().toLowerCase(Locale.ROOT) : "asc";
            if (parts.length > 2 || column == null || !(direction.equals("asc") || direction.equals("desc"))) {
                throw ApiException.invalidParameter("sort", "INVALID_SORT", "must be one of "
                        + String.join(", ", columns.keySet().stream().sorted().toList()) + " with asc or desc");
            }
            orders.add(column + " " + direction.toUpperCase(Locale.ROOT));
        }
        orders.add(tieBreaker);
        return String.join(", ", orders);
    }
}
