package com.wfp.inbound.shipment;

import com.wfp.inbound.common.error.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The sort whitelist of UC-INBOUND-006 and 007 (TL-13) as an SQL {@code ORDER BY} list. */
record ShipmentSort(String sql) {

    private static final Map<String, String> COLUMNS = Map.of("createdAt", "created_at",
            "expectedArrivalDate", "expected_arrival_date", "shipmentNumber", "shipment_number");

    /** Parses repeated {@code sort=<field>[,<asc|desc>]} values; anything else is {@code 400 VALIDATION_FAILED}. */
    static ShipmentSort parse(List<String> values, String defaultSort) {
        List<String> orders = new ArrayList<>();
        for (String value : values == null || values.isEmpty() ? List.of(defaultSort) : values) {
            String[] parts = value.split(",", -1);
            String column = COLUMNS.get(parts[0].strip());
            if (parts.length > 2 || column == null) {
                throw ApiException.invalidParameter("sort", "INVALID_SORT",
                        "sort field must be one of createdAt, expectedArrivalDate, shipmentNumber");
            }
            String direction = parts.length == 2 ? parts[1].strip().toLowerCase(Locale.ROOT) : "asc";
            if (!direction.equals("asc") && !direction.equals("desc")) {
                throw ApiException.invalidParameter("sort", "INVALID_SORT", "sort direction must be asc or desc");
            }
            // drafts without a date come last in both directions; other columns are never null
            orders.add(column + " " + direction + (column.equals("expected_arrival_date") ? " NULLS LAST" : ""));
        }
        orders.add("id"); // final tie-breaker: stable paging
        return new ShipmentSort(String.join(", ", orders));
    }
}
