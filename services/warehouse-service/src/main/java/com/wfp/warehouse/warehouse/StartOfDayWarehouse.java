package com.wfp.warehouse.warehouse;

import java.time.LocalTime;
import java.util.UUID;

/** What the start-of-day job needs to know about an active warehouse. */
public record StartOfDayWarehouse(UUID id, String timeZone, LocalTime dayStartTime) {
}
