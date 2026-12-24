package com.wfp.fulfillment.readmodel;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code fulfillment.backfill.*}. {@code mode} is {@code force} to read everything again on start; any other value
 * fills an empty table only.
 */
@ConfigurationProperties("fulfillment.backfill")
public record BackfillProperties(String mode, String catalogUrl, String tokenUri, String clientId,
                                 String clientSecret, Duration connectTimeout, Duration readTimeout,
                                 Duration retryDelay) {

    boolean force() {
        return "force".equalsIgnoreCase(mode);
    }

    /** Keeps the secret out of logs. */
    @Override
    public String toString() {
        return "BackfillProperties[" + mode + ", " + catalogUrl + ", " + clientId + "]";
    }
}
