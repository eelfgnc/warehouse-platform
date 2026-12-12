package com.wfp.catalog.common.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

/** Failure handling of the relay (ADR-0018 6.1): stop at the first failure, count it, keep the row pending. */
class OutboxRelayTest {

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final OutboxEventRepository repository = mock(OutboxEventRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-01T10:00:00Z"), ZoneOffset.UTC);
    private final OutboxRelay relay = new OutboxRelay(repository, kafka,
            new OutboxProperties(Duration.ofMillis(500), 10, Duration.ofSeconds(1)), clock);

    private static OutboxEvent row(String key) {
        return new OutboxEvent(UUID.randomUUID(), "t", key, "type", key, "{}", Instant.now());
    }

    @Test
    @SuppressWarnings("unchecked")
    void stopsAtFirstFailure_soLaterEventsNeverOvertake() {
        OutboxEvent first = row("a");
        OutboxEvent second = row("a");
        when(repository.lockPending(10)).thenReturn(List.of(first, second));
        when(kafka.send(eq("t"), eq("a"), any())).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));

        assertThat(relay.publishPending()).isZero();

        assertThat(first.getSentAt()).isNull();
        assertThat(first.getAttempts()).isEqualTo(1);
        assertThat(first.getLastError()).contains("broker down");
        assertThat(second.getAttempts()).isZero();
        verify(kafka).send(eq("t"), eq("a"), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void marksRowsSentAfterAcknowledgement() {
        OutboxEvent event = row("b");
        when(repository.lockPending(10)).thenReturn(List.of(event));
        var metadata = new org.apache.kafka.clients.producer.RecordMetadata(
                new org.apache.kafka.common.TopicPartition("t", 0), 0, 0, 0, 0, 0);
        when(kafka.send(eq("t"), eq("b"), any())).thenReturn(CompletableFuture.completedFuture(
                new SendResult<>(null, metadata)));

        assertThat(relay.publishPending()).isEqualTo(1);

        assertThat(event.getSentAt()).isEqualTo(clock.instant());
        assertThat(event.getAttempts()).isZero();
    }

    @Test
    void nothingPending_sendsNothing() {
        when(repository.lockPending(10)).thenReturn(List.of());
        assertThat(relay.publishPending()).isZero();
        verify(kafka, never()).send(any(String.class), any(String.class), any(String.class));
    }

    @Test
    void lastErrorIsTruncated() {
        OutboxEvent event = row("c");
        event.markFailed("x".repeat(5000));
        assertThat(event.getLastError()).hasSize(1000);
    }
}
