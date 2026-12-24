package com.wfp.warehouse.staff;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * A thread of its own for the sync worker. The default scheduler runs all fixed-delay tasks on one thread, so a slow
 * Keycloak would also stop the outbox relay.
 */
@Configuration
@EnableConfigurationProperties(StaffSyncProperties.class)
class StaffSyncSchedulerConfig {

    static final String NAME = "staffSyncScheduler";

    /** Not a default candidate: otherwise Spring Boot would not create the scheduler of the other tasks. */
    @Bean(name = NAME, defaultCandidate = false)
    ThreadPoolTaskScheduler staffSyncScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("staff-sync-");
        return scheduler;
    }
}
