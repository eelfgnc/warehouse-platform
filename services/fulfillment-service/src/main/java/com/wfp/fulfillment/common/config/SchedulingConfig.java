package com.wfp.fulfillment.common.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables the outbox relay and the retention job. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
