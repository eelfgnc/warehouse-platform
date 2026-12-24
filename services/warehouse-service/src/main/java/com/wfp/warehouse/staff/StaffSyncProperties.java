package com.wfp.warehouse.staff;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code warehouse.provisioning.sync.*}: the sync worker and its retry policy (UC-WAREHOUSE-017 BR-2, ADR-0018
 * decision 8). {@code lease} must be longer than all Keycloak calls of one push or one creation. The poll delay is
 * read directly by the scheduler annotation.
 */
@ConfigurationProperties("warehouse.provisioning.sync")
record StaffSyncProperties(int batchSize, int maxAttempts, Duration initialBackoff, Duration maxBackoff,
                           Duration lease) {

    /** The wait after the given failed attempt (1 = first): doubles each time up to the maximum. */
    Duration backoffAfter(int attempt) {
        Duration wait = initialBackoff;
        for (int i = 1; i < attempt && wait.compareTo(maxBackoff) < 0; i++) {
            wait = wait.multipliedBy(2);
        }
        return wait.compareTo(maxBackoff) < 0 ? wait : maxBackoff;
    }
}
