package com.wfp.catalog.common.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.wfp.catalog.support.CloudEvents;
import com.wfp.catalog.support.IntegrationTestBase;
import com.wfp.catalog.support.KafkaTestSupport;
import com.wfp.catalog.support.TestEventListener;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import com.wfp.catalog.common.outbox.OutboundEvent;
import com.wfp.catalog.common.outbox.OutboxPublisher;

class IdempotentConsumerIntegrationTest extends IntegrationTestBase {

    @Autowired IdempotentConsumer inbox;
    @Autowired JdbcClient jdbc;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired TestEventListener listener;
    @Autowired OutboxPublisher publisher;
    @Autowired TransactionTemplate tx;

    private long processedCount(UUID eventId) {
        return jdbc.sql("SELECT count(*) FROM processed_event WHERE event_id = ?").param(eventId)
                .query(Long.class).single();
    }

    @Test
    void duplicateDelivery_runsTheHandlerOnce() {
        UUID id = UUID.randomUUID();
        AtomicInteger calls = new AtomicInteger();
        List<IncomingEvent> seen = new ArrayList<>();
        String json = CloudEvents.inboundShipmentSubmitted(id);

        boolean first = inbox.handle("topic", json, e -> { calls.incrementAndGet(); seen.add(e); });
        boolean second = inbox.handle("topic", json, e -> calls.incrementAndGet());

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(calls).hasValue(1);
        assertThat(processedCount(id)).isEqualTo(1);
        IncomingEvent event = seen.getFirst();
        assertThat(event.type()).isEqualTo("inbound.InboundShipmentSubmitted.v1");
        assertThat(event.sellerId()).hasToString("0198c3a0-0000-7000-8000-0000000000a1");
        assertThat(event.data().path("lines").get(0).path("trackingMode").asString()).isEqualTo("QUANTITY");
    }

    @Test
    void failingHandler_rollsBackTheInboxRow_soRedeliveryIsProcessed() {
        UUID id = UUID.randomUUID();
        String json = CloudEvents.inboundShipmentSubmitted(id);

        assertThatThrownBy(() -> inbox.handle("topic", json, e -> { throw new IllegalStateException("boom"); }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(processedCount(id)).isZero();

        assertThat(inbox.handle("topic", json, e -> { })).isTrue();
        assertThat(processedCount(id)).isEqualTo(1);
    }

    @Test
    void kafkaRedelivery_isIgnored() {
        UUID id = UUID.randomUUID();
        String json = CloudEvents.inboundShipmentSubmitted(id);

        kafka.send(TestEventListener.TOPIC, "shipment-1", json);
        kafka.send(TestEventListener.TOPIC, "shipment-1", json); // the same event delivered again
        kafka.send(TestEventListener.TOPIC, "shipment-2", CloudEvents.inboundShipmentSubmitted(UUID.randomUUID()));

        await().atMost(Duration.ofSeconds(30)).until(() -> listener.handledEventIds.size() >= 2);
        assertThat(listener.handledEventIds.stream().filter(id.toString()::equals)).hasSize(1);
        assertThat(processedCount(id)).isEqualTo(1);
    }

    private static void awaitDeadLetter(org.apache.kafka.clients.consumer.KafkaConsumer<String, String> dlt, String value) {
        var records = new ArrayList<org.apache.kafka.clients.consumer.ConsumerRecord<String, String>>();
        await().atMost(Duration.ofSeconds(40)).until(() -> {
            records.addAll(KafkaTestSupport.poll(dlt, 1, Duration.ofSeconds(2)));
            return records.stream().anyMatch(r -> value.equals(r.value()));
        });
    }

    @Test
    void unparsableMessage_isSentToTheDeadLetterTopic() {
        String message = "this is not a cloud event";
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TestEventListener.TOPIC + ".dlt")) {
            kafka.send(TestEventListener.TOPIC, "poison", message);

            awaitDeadLetter(dlt, message);
        }
    }

    @Test
    void poisonMessage_isNotRetried() {
        String poison = "{\"broken\": true}";
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TestEventListener.TOPIC + ".dlt")) {
            kafka.send(TestEventListener.TOPIC, "poison2", poison);
            awaitDeadLetter(dlt, poison);
        }
        assertThat(listener.deliveries.get(poison)).hasValue(1);
    }

    @Test
    void transientFailure_isRetriedThreeTimesThenDeadLettered() {
        String message = "transient " + UUID.randomUUID();
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TestEventListener.TRANSIENT_TOPIC + ".dlt")) {
            kafka.send(TestEventListener.TRANSIENT_TOPIC, "t", message);
            awaitDeadLetter(dlt, message);
        }
        assertThat(listener.deliveries.get(message)).hasValue(3);
    }

    @Test
    void traceparentOfTheEventIsContinuedInTheHandlerAndInEventsItWrites() {
        UUID id = UUID.randomUUID();
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String json = CloudEvents.inboundShipmentSubmitted(id).replace("\"unknownFutureAttribute\"",
                "\"traceparent\":\"00-" + traceId + "-00f067aa0ba902b7-01\",\"unknownFutureAttribute\"");

        inbox.handle("topic", json, e -> assertThat(org.slf4j.MDC.get("traceId")).isEqualTo(traceId));
        assertThat(org.slf4j.MDC.get("traceId")).isNull(); // restored afterwards

        UUID written = tx.execute(s -> {
            var holder = new java.util.concurrent.atomic.AtomicReference<UUID>();
            inbox.handle("topic", CloudEvents.inboundShipmentSubmitted(UUID.randomUUID()).replace("\"unknownFutureAttribute\"",
                    "\"traceparent\":\"00-" + traceId + "-00f067aa0ba902b7-01\",\"unknownFutureAttribute\""),
                    e -> holder.set(publisher.publish(new OutboundEvent("t.trace", "k", "x.Y.v1", "k", null, java.util.Map.of()))));
            return holder.get();
        });
        String payload = jdbc.sql("SELECT payload::text FROM outbox_event WHERE event_id = ?").param(written)
                .query(String.class).single();
        assertThat(payload).contains("00-" + traceId + "-00f067aa0ba902b7-01");
    }
}
