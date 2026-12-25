package com.wfp.activity.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/** UC-ACTIVITY-002 BR-2: how the seller-visible allowlist is configured. */
class AuditPropertiesTest {

    /** Deny by default: without the property no action is visible. */
    @Test
    void withoutPropertyNothingIsVisible() {
        assertThat(new AuditProperties(null).sellerVisibleActions()).isEmpty();
    }

    /** The environment variable named in application.yml replaces the list. */
    @Test
    void environmentVariableSetsTheList() {
        var environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        Map.of("ACTIVITY_AUDIT_SELLERVISIBLEACTIONS", "ORDER_PICKED,ORDER_PACKED")));
        ConfigurationPropertySources.attach(environment);

        var bound = Binder.get(environment).bind("activity.audit", AuditProperties.class).get();

        assertThat(bound.sellerVisibleActions()).containsExactlyInAnyOrder("ORDER_PICKED", "ORDER_PACKED");
    }
}
