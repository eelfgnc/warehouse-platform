package com.wfp.catalog.common.outbox;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes pending outbox rows to Kafka in {@code seq} order (ADR-0006, ADR-0018 6.1).
 *
 * <p><b>Single active relay.</b> Every batch first takes a transaction-scoped PostgreSQL advisory lock and does
 * nothing if another instance holds it. Row locks alone (SKIP LOCKED) are not enough: a second instance would
 * skip the rows locked by the first and publish later rows, so an event could overtake an earlier event of the
 * same aggregate. Keep this lock when copying the class.
 *
 * <p>Each row is sent and acknowledged (idempotent producer, {@code acks=all}) before it is marked sent, and the
 * batch stops at the first failure. Delivery is at-least-once: a crash between the acknowledgement and the commit
 * re-sends the row, which consumers tolerate through their inbox. While Kafka is down the relay backs off
 * (doubling, at most 30 s) and logs the stack trace only for the first failure.
 *
 * <p>The envelope's {@code traceparent} is also sent as Kafka header, and {@code content-type} marks the
 * CloudEvents structured mode (ADR-0012).
 */
@Component
public class OutboxRelay {

    /** Arbitrary constant, unique per service database (hash of "catalog-service outbox relay"). */
    static final long RELAY_LOCK_KEY = 0x6361_7461_6C6F_6701L;
    private static final Duration MAX_BACKOFF = Duration.ofSeconds(30);

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxEventRepository repository;
    private final KafkaTemplate<String, String> kafka;
    private final OutboxProperties properties;
    private final JsonMapper json;
    private final Clock clock;

    private int consecutiveFailures;
    private Instant retryNotBefore = Instant.MIN;

    public OutboxRelay(OutboxEventRepository repository, KafkaTemplate<String, String> kafka,
                       OutboxProperties properties, JsonMapper json, Clock clock) {
        this.repository = repository;
        this.kafka = kafka;
        this.properties = properties;
        this.json = json;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${catalog.outbox.relay-delay}")
    @Transactional
    public int publishPending() {
        if (clock.instant().isBefore(retryNotBefore) || !repository.tryRelayLock(RELAY_LOCK_KEY)) {
            return 0;
        }
        List<OutboxEvent> pending = repository.lockPending(properties.batchSize());
        int sent = 0;
        for (OutboxEvent event : pending) {
            try {
                kafka.send(record(event)).get(properties.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);
                event.markSent(clock.instant());
                sent++;
                consecutiveFailures = 0;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                event.markFailed(e.getClass().getSimpleName() + ": " + e.getMessage());
                backOff();
                if (consecutiveFailures == 1) {
                    log.warn("Publishing outbox event {} failed, backing off", event.getEventId(), e);
                } else {
                    log.warn("Publishing outbox event {} failed again (attempt {}): {}", event.getEventId(),
                            event.getAttempts(), e.toString());
                }
                break;
            }
        }
        return sent;
    }

    private void backOff() {
        consecutiveFailures++;
        long factor = 1L << Math.min(consecutiveFailures, 10);
        Duration delay = properties.relayDelay().multipliedBy(factor);
        retryNotBefore = clock.instant().plus(delay.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : delay);
    }

    private ProducerRecord<String, String> record(OutboxEvent event) {
        var record = new ProducerRecord<>(event.getTopic(), event.getMessageKey(), event.getPayload());
        String traceparent = json.readTree(event.getPayload()).path("traceparent").asString(null);
        if (traceparent != null) {
            record.headers().add("traceparent", traceparent.getBytes(StandardCharsets.UTF_8));
        }
        record.headers().add("content-type", "application/cloudevents+json".getBytes(StandardCharsets.UTF_8));
        return record;
    }
}
