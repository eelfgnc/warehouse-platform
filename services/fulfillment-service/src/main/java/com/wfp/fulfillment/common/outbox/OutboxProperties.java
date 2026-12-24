package com.wfp.fulfillment.common.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code fulfillment.outbox.*}: relay polling interval is read directly by the scheduler annotation. */
@ConfigurationProperties("fulfillment.outbox")
public record OutboxProperties(Duration relayDelay, int batchSize, Duration sendTimeout) {
}
