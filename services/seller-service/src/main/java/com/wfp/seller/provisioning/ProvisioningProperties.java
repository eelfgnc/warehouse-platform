package com.wfp.seller.provisioning;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code seller.provisioning.*}: the Keycloak Admin API client {@code seller-provisioning} (ADR-0017 B1) and the retry
 * policy (ADR-0018 decision 8). The poll delay is read directly by the scheduler annotation.
 */
@ConfigurationProperties("seller.provisioning")
public record ProvisioningProperties(String keycloakUrl, String realm, String clientId, String clientSecret,
                                     Duration connectTimeout, Duration readTimeout, int batchSize, int maxAttempts,
                                     Duration initialBackoff, Duration maxBackoff) {

    /** The wait after the given failed attempt (1 = first): doubles each time up to the maximum. */
    Duration backoffAfter(int attempt) {
        Duration wait = initialBackoff;
        for (int i = 1; i < attempt && wait.compareTo(maxBackoff) < 0; i++) {
            wait = wait.multipliedBy(2);
        }
        return wait.compareTo(maxBackoff) < 0 ? wait : maxBackoff;
    }

    /** Keeps the secret out of logs. */
    @Override
    public String toString() {
        return "ProvisioningProperties[" + keycloakUrl + ", " + realm + ", " + clientId + "]";
    }
}
