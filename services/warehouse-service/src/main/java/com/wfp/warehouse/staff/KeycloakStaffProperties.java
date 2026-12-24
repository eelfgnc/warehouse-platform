package com.wfp.warehouse.staff;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code warehouse.provisioning.*}: the Keycloak Admin API client {@code warehouse-provisioning} (ADR-0017 B1). */
@ConfigurationProperties("warehouse.provisioning")
record KeycloakStaffProperties(String keycloakUrl, String realm, String clientId, String clientSecret,
                               Duration connectTimeout, Duration readTimeout) {

    /** Keeps the secret out of logs. */
    @Override
    public String toString() {
        return "KeycloakStaffProperties[" + keycloakUrl + ", " + realm + ", " + clientId + "]";
    }
}
