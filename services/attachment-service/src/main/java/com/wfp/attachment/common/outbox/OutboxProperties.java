package com.wfp.attachment.common.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code attachment.outbox.*}: relay polling interval is read directly by the scheduler annotation. */
@ConfigurationProperties("attachment.outbox")
public record OutboxProperties(Duration relayDelay, int batchSize, Duration sendTimeout) {
}
