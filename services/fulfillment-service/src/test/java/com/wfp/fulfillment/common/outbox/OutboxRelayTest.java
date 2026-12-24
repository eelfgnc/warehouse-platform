package com.wfp.fulfillment.common.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import tools.jackson.databind.json.JsonMapper;

/** Relay behaviour that needs no containers: singleton lock, failure handling, backoff, headers. */
class OutboxRelayTest {

    /** A clock the test can move. */
    static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-10-01T10:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final OutboxEventRepository repository = mock(OutboxEventRepository.class);
    private final MutableClock clock = new MutableClock();
    private final OutboxRelay relay = new OutboxRelay(repository, kafka,
            new OutboxProperties(Duration.ofMillis(500), 10, Duration.ofSeconds(1)), JsonMapper.builder().build(), clock);

    @BeforeEach
    void lockAvailable() {
        when(repository.tryRelayLock(OutboxRelay.RELAY_LOCK_KEY)).thenReturn(true);
    }

    private static OutboxEvent row(String key, String payload) {
        return new OutboxEvent(UUID.randomUUID(), "t", key, "type", key, payload, Instant.now());
    }

    private static CompletableFuture<SendResult<String, String>> acknowledged() {
        var metadata = new RecordMetadata(new TopicPartition("t", 0), 0, 0, 0, 0, 0);
        return CompletableFuture.completedFuture(new SendResult<>(null, metadata));
    }

    @Test
    void doesNothingWhenAnotherInstanceHoldsTheRelayLock() {
        when(repository.tryRelayLock(OutboxRelay.RELAY_LOCK_KEY)).thenReturn(false);

        assertThat(relay.publishPending()).isZero();

        verify(repository, never()).lockPending(any(Integer.class));
        verify(kafka, never()).send(any(ProducerRecord.class));
    }

    @Test
    void stopsAtFirstFailure_soLaterEventsNeverOvertake() {
        OutboxEvent first = row("a", "{}");
        OutboxEvent second = row("a", "{}");
        when(repository.lockPending(10)).thenReturn(List.of(first, second));
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));

        assertThat(relay.publishPending()).isZero();

        assertThat(first.getSentAt()).isNull();
        assertThat(first.getAttempts()).isEqualTo(1);
        assertThat(first.getLastError()).contains("broker down");
        assertThat(second.getAttempts()).isZero();
        verify(kafka, times(1)).send(any(ProducerRecord.class));
    }

    @Test
    void backsOffWhileKafkaIsDown_thenRetries() {
        OutboxEvent event = row("a", "{}");
        when(repository.lockPending(10)).thenReturn(List.of(event));
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("down")));

        relay.publishPending();
        relay.publishPending(); // inside the backoff window: not even tried
        verify(repository, times(1)).lockPending(10);

        clock.now = clock.now.plusSeconds(60);
        relay.publishPending();
        verify(repository, times(2)).lockPending(10);
        assertThat(event.getAttempts()).isEqualTo(2);
    }

    @Test
    void marksRowsSentAfterAcknowledgement_andSendsTraceHeaders() {
        String payload = "{\"traceparent\":\"00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01\",\"data\":{}}";
        OutboxEvent event = row("b", payload);
        when(repository.lockPending(10)).thenReturn(List.of(event));
        when(kafka.send(any(ProducerRecord.class))).thenReturn(acknowledged());

        assertThat(relay.publishPending()).isEqualTo(1);

        assertThat(event.getSentAt()).isEqualTo(clock.instant());
        assertThat(event.getAttempts()).isZero();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, String>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka).send(sent.capture());
        assertThat(sent.getValue().key()).isEqualTo("b");
        assertThat(sent.getValue().value()).isEqualTo(payload);
        assertThat(new String(sent.getValue().headers().lastHeader("traceparent").value()))
                .isEqualTo("00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
        assertThat(new String(sent.getValue().headers().lastHeader("content-type").value()))
                .isEqualTo("application/cloudevents+json");
    }

    @Test
    void eventWithoutTraceparent_hasNoTraceHeader() {
        when(repository.lockPending(10)).thenReturn(List.of(row("c", "{\"data\":{}}")));
        when(kafka.send(any(ProducerRecord.class))).thenReturn(acknowledged());

        relay.publishPending();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, String>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka).send(sent.capture());
        assertThat(sent.getValue().headers().lastHeader("traceparent")).isNull();
    }

    @Test
    void nothingPending_sendsNothing() {
        when(repository.lockPending(10)).thenReturn(List.of());
        assertThat(relay.publishPending()).isZero();
        verify(kafka, never()).send(any(ProducerRecord.class));
    }

    @Test
    void lastErrorIsTruncated() {
        OutboxEvent event = row("c", "{}");
        event.markFailed("x".repeat(5000));
        assertThat(event.getLastError()).hasSize(1000);
    }
}
