package com.wfp.warehouse.common.web;

import com.wfp.warehouse.common.error.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Sort;

/** Repeatable {@code sort=<field>[,<asc|desc>]} parameters with a whitelist (api-conventions section 6). */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SortParameter {

    /**
     * {@code id} is always added last, so pages are stable. An unlisted field or direction is
     * {@code 400 VALIDATION_FAILED}.
     *
     * @param values raw parameter values ({@code null} if not sent); read them from the servlet request, because
     *               Spring would split {@code code,asc} at the comma
     */
    public static Sort parse(String[] values, Sort defaultSort, Set<String> fields) {
        if (values == null) {
            return defaultSort.and(Sort.by("id"));
        }
        List<Sort.Order> orders = new ArrayList<>();
        for (String value : values) {
            String[] parts = value.split(",", -1);
            String field = parts[0].trim();
            if (parts.length > 2 || !fields.contains(field)) {
                throw ApiException.invalidParameter("sort", "INVALID_SORT",
                        "sort field must be one of " + String.join(", ", new TreeSet<>(fields)));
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
