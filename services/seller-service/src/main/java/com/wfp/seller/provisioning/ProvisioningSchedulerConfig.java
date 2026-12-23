package com.wfp.seller.provisioning;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * A thread of its own for the sync worker. The default scheduler runs all fixed-delay tasks on one thread, so a slow
 * Keycloak would also stop the outbox relay.
 */
@Configuration
class ProvisioningSchedulerConfig {

    static final String NAME = "provisioningScheduler";

    /** Not a default candidate: otherwise Spring Boot would not create the scheduler of the other tasks. */
    @Bean(name = NAME, defaultCandidate = false)
    ThreadPoolTaskScheduler provisioningScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("provisioning-");
        return scheduler;
    }
}
