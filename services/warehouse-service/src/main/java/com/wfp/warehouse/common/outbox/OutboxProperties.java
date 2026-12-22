package com.wfp.warehouse.common.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code warehouse.outbox.*}: relay polling interval is read directly by the scheduler annotation. */
@ConfigurationProperties("warehouse.outbox")
public record OutboxProperties(Duration relayDelay, int batchSize, Duration sendTimeout) {
}
