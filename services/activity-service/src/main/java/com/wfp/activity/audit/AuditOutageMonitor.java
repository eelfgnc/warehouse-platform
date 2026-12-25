package com.wfp.activity.audit;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.listener.RetryListener;
import org.springframework.stereotype.Component;

/**
 * Makes a paused audit consumer visible: the gauge {@value #GAUGE} is 1 while an event waits for the database, one
 * {@code WARN} marks the start, another one every {@link #REMINDER} and one {@code INFO} the end. Only class names
 * and the SQLState are logged: exception messages can quote values of the event.
 */
@Component
@Slf4j
class AuditOutageMonitor implements RetryListener {

    static final String GAUGE = "audit.consumer.database.unavailable";
    static final Duration REMINDER = Duration.ofMinutes(5);

    private final Clock clock;

    // Written by the single consumer thread of audit.events, read by the metrics scrape.
    private volatile Instant since;
    private Instant lastWarning;
    private int failedAttempts;

    AuditOutageMonitor(Clock clock, MeterRegistry meters) {
        this.clock = clock;
        Gauge.builder(GAUGE, this, monitor -> monitor.since == null ? 0 : 1)
                .description("1 while audit.events is paused because the database is unavailable")
                .register(meters);
    }

    @Override
    public void failedDelivery(ConsumerRecord<?, ?> record, Exception failure, int deliveryAttempt) {
        String root = NestedExceptionUtils.getMostSpecificCause(failure).getClass().getSimpleName();
        if (!DatabaseFailures.isUnavailable(failure)) {
            // bounded attempts (TL-9); the dead-lettering logs its own ERROR
            log.warn("Attempt {} to record audit event {}-{}@{} failed: {}", deliveryAttempt, record.topic(),
                    record.partition(), record.offset(), root);
            return;
        }
        Instant now = clock.instant();
        failedAttempts++;
        if (since == null) {
            since = now;
            lastWarning = now;
            log.warn("Database unavailable: audit.events is paused and record {}-{}@{} is retried until it is back "
                            + "(root={} sqlState={})", record.topic(), record.partition(), record.offset(), root,
                    DatabaseFailures.sqlState(failure));
        } else if (!now.isBefore(lastWarning.plus(REMINDER))) {
            lastWarning = now;
            log.warn("Database still unavailable: audit.events is paused since {}, {} failed attempts "
                    + "(root={} sqlState={})", since, failedAttempts, root, DatabaseFailures.sqlState(failure));
        }
    }

    /** An event went to the dead-letter topic: the consumer is moving again. */
    @Override
    public void recovered(ConsumerRecord<?, ?> record, Exception failure) {
        databaseReachable();
    }

    /** Ends an outage, if there is one. */
    void databaseReachable() {
        if (since != null) {
            log.info("Database is back: audit.events continues after {} and {} failed attempts",
                    Duration.between(since, clock.instant()), failedAttempts);
            since = null;
            failedAttempts = 0;
        }
    }
}
