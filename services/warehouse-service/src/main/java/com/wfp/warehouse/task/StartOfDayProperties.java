package com.wfp.warehouse.task;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code tick} and {@code initial-delay} are read by the schedule itself. {@code lease}: how long a run that shows no
 * progress stays with its instance; it is renewed before every task.
 */
@ConfigurationProperties("warehouse.start-of-day")
record StartOfDayProperties(Duration lease) {
}
