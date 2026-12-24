package com.wfp.inventory.common.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code inventory.outbox.*}: relay polling interval is read directly by the scheduler annotation. */
@ConfigurationProperties("inventory.outbox")
public record OutboxProperties(Duration relayDelay, int batchSize, Duration sendTimeout) {
}
