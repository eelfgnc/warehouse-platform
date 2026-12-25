package com.wfp.warehouse.task;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** A thread of its own, so a long start of day does not stop the outbox relay. */
@Configuration
@EnableConfigurationProperties(StartOfDayProperties.class)
class StartOfDaySchedulerConfig {

    static final String NAME = "startOfDayScheduler";

    /** Not a default candidate: otherwise Spring Boot would not create the scheduler of the other tasks. */
    @Bean(name = NAME, defaultCandidate = false)
    ThreadPoolTaskScheduler startOfDayScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("start-of-day-");
        return scheduler;
    }
}
