package com.wfp.seller.application;

import java.time.Instant;
import java.util.List;

/** Validated list filters of UC-SELLER-003; null or empty means "not filtered". */
record ApplicationFilter(List<ApplicationStatus> statuses, String q, Instant submittedFrom, Instant submittedTo) {
}
