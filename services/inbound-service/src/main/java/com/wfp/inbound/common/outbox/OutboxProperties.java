package com.wfp.inbound.common.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code inbound.outbox.*}: relay polling interval is read directly by the scheduler annotation. */
@ConfigurationProperties("inbound.outbox")
public record OutboxProperties(Duration relayDelay, int batchSize, Duration sendTimeout) {
}
