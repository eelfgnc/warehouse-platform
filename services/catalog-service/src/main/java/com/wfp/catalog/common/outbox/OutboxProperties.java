package com.wfp.catalog.common.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code catalog.outbox.*}: relay polling interval is read directly by the scheduler annotation. */
@ConfigurationProperties("catalog.outbox")
public record OutboxProperties(Duration relayDelay, int batchSize, Duration sendTimeout) {
}
