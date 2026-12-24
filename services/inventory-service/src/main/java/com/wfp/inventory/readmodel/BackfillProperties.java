package com.wfp.inventory.readmodel;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code inventory.backfill.*}. {@code mode} is {@code force} to read everything again on start; any other value fills
 * empty tables only.
 */
@ConfigurationProperties("inventory.backfill")
public record BackfillProperties(String mode, String catalogUrl, String warehouseUrl, String tokenUri, String clientId,
                                 String clientSecret, Duration connectTimeout, Duration readTimeout,
                                 Duration retryDelay) {

    boolean force() {
        return "force".equalsIgnoreCase(mode);
    }

    /** Keeps the secret out of logs. */
    @Override
    public String toString() {
        return "BackfillProperties[" + mode + ", " + catalogUrl + ", " + warehouseUrl + ", " + clientId + "]";
    }
}
