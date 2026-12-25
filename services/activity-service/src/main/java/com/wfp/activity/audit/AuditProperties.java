package com.wfp.activity.audit;

import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the audit log.
 *
 * @param sellerVisibleActions the only actions a seller can see (UC-ACTIVITY-002 BR-2). It is an allowlist, so a new
 *                             action stays hidden until it is added here; without the property nothing is visible.
 */
@ConfigurationProperties("activity.audit")
public record AuditProperties(Set<String> sellerVisibleActions) {

    public AuditProperties {
        sellerVisibleActions = sellerVisibleActions == null ? Set.of() : Set.copyOf(sellerVisibleActions);
    }
}
