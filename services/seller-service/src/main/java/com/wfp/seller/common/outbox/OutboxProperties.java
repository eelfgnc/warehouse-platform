package com.wfp.seller.common.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code seller.outbox.*}: relay polling interval is read directly by the scheduler annotation. */
@ConfigurationProperties("seller.outbox")
public record OutboxProperties(Duration relayDelay, int batchSize, Duration sendTimeout) {
}
