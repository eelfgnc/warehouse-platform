package com.wfp.catalog.common.outbox;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publishes pending outbox rows to Kafka in {@code seq} order (ADR-0006, ADR-0018 6.1).
 *
 * <p>A batch runs in one transaction that holds row locks ({@code FOR UPDATE SKIP LOCKED}), so two instances
 * never publish the same row. Each row is sent and acknowledged (idempotent producer, {@code acks=all}) before
 * it is marked sent. The batch stops at the first failure so a later event never overtakes an earlier one.
 * Delivery is at-least-once: a crash between the Kafka acknowledgement and the commit re-sends the row,
 * which consumers tolerate through their inbox.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxEventRepository repository;
    private final KafkaTemplate<String, String> kafka;
    private final OutboxProperties properties;
    private final Clock clock;

    public OutboxRelay(OutboxEventRepository repository, KafkaTemplate<String, String> kafka,
                       OutboxProperties properties, Clock clock) {
        this.repository = repository;
        this.kafka = kafka;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${catalog.outbox.relay-delay}")
    @Transactional
    public int publishPending() {
        List<OutboxEvent> pending = repository.lockPending(properties.batchSize());
        int sent = 0;
        for (OutboxEvent event : pending) {
            try {
                SendResult<String, String> result = kafka.send(event.getTopic(), event.getMessageKey(), event.getPayload())
                        .get(properties.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);
                event.markSent(clock.instant());
                sent++;
                log.debug("Published outbox event {} to {}-{}", event.getEventId(),
                        result.getRecordMetadata().topic(), result.getRecordMetadata().partition());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                event.markFailed(e.getClass().getSimpleName() + ": " + e.getMessage());
                log.warn("Publishing outbox event {} failed (attempt {})", event.getEventId(), event.getAttempts(), e);
                break;
            }
        }
        return sent;
    }
}
