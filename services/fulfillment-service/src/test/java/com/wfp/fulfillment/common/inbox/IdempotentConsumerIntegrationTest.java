package com.wfp.fulfillment.common.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.wfp.fulfillment.support.CloudEvents;
import com.wfp.fulfillment.support.IntegrationTestBase;
import com.wfp.fulfillment.support.KafkaTestSupport;
import com.wfp.fulfillment.support.TestEventListener;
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
import com.wfp.fulfillment.common.outbox.OutboundEvent;
import com.wfp.fulfillment.common.outbox.OutboxPublisher;

class IdempotentConsumerIntegrationTest extends IntegrationTestBase {

    private static final String SUBMITTED = TestEventListener.SUBMITTED;
    private static final String CANCELLED = TestEventListener.CANCELLED;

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
    void typedHandle_mapsDataIgnoringUnknownFields() {
        UUID id = UUID.randomUUID();
        String json = CloudEvents.inboundShipmentSubmitted(id).replace("\"lines\"", "\"futureField\":1,\"lines\"");
        var seen = new ArrayList<TestEventListener.ShipmentData>();

        assertThat(inbox.handle("topic", json, SUBMITTED, TestEventListener.ShipmentData.class, (e, d) -> seen.add(d))).isTrue();

        assertThat(seen.getFirst().lines().getFirst().trackingMode()).isEqualTo(TestEventListener.Mode.QUANTITY);
    }

    @Test
    void typedHandle_unknownEnumValue_isNonRetryableAndLeavesNoInboxRow() {
        UUID id = UUID.randomUUID();
        String json = CloudEvents.inboundShipmentSubmitted(id).replace("QUANTITY", "HOLOGRAM");

        assertThatThrownBy(() -> inbox.handle("topic", json, SUBMITTED, TestEventListener.ShipmentData.class, (e, d) -> { }))
                .isInstanceOf(NonRetryableEventException.class);
        assertThat(processedCount(id)).isZero();
    }

    @Test
    void typedHandle_missingData_isNonRetryable() {
        String json = CloudEvents.inboundShipmentSubmitted(UUID.randomUUID()).replaceAll("\"data\":\\{.*\\}\\}", "\"x\":1}");

        assertThatThrownBy(() -> inbox.handle("topic", json, SUBMITTED, TestEventListener.ShipmentData.class, (e, d) -> { }))
                .isInstanceOf(NonRetryableEventException.class);
    }

    @Test
    void typedHandle_handlerFailure_staysTransient() {
        String json = CloudEvents.inboundShipmentSubmitted(UUID.randomUUID());

        assertThatThrownBy(() -> inbox.handle("topic", json, SUBMITTED, TestEventListener.ShipmentData.class,
                (e, d) -> { throw new IllegalStateException("read model row missing"); }))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void typedHandle_otherEventType_isAcknowledgedAndIgnoredBeforeMapping() {
        UUID id = UUID.randomUUID();
        // data that could never map to ShipmentData (primitive-like mismatch), as a real cancellation has no lines
        String json = CloudEvents.inboundEvent(id, CANCELLED, "{\"reason\":\"seller request\"}");
        var calls = new AtomicInteger();

        boolean ran = inbox.handle("topic", json, SUBMITTED, TestEventListener.ShipmentData.class,
                (e, d) -> calls.incrementAndGet());

        assertThat(ran).isFalse();
        assertThat(calls).hasValue(0);
        assertThat(processedCount(id)).isZero();
    }

    @Test
    void typedHandle_duplicate_runsOnceInsideATransactionWithTheEventTrace() {
        UUID id = UUID.randomUUID();
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        String json = CloudEvents.inboundShipmentSubmitted(id).replace("\"unknownFutureAttribute\"",
                "\"traceparent\":\"00-" + traceId + "-00f067aa0ba902b7-01\",\"unknownFutureAttribute\"");
        var calls = new AtomicInteger();
        var traces = new ArrayList<String>();
        var inTx = new ArrayList<Boolean>();

        boolean first = inbox.handle("topic", json, SUBMITTED, TestEventListener.ShipmentData.class, (e, d) -> {
            calls.incrementAndGet();
            traces.add(org.slf4j.MDC.get("traceId"));
            inTx.add(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
        });
        boolean second = inbox.handle("topic", json, SUBMITTED, TestEventListener.ShipmentData.class,
                (e, d) -> calls.incrementAndGet());

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(calls).hasValue(1);
        assertThat(processedCount(id)).isEqualTo(1);
        assertThat(inTx).containsExactly(true);
        assertThat(traces).containsExactly(traceId);
    }

    @Test
    void multipleTypesOnOneTopic_oneHandleCallPerEvent_oneInboxRowEach() {
        UUID submitted = UUID.randomUUID();
        UUID cancelled = UUID.randomUUID();
        UUID received = UUID.randomUUID();
        kafka.send(TestEventListener.MULTI_TOPIC, "s", CloudEvents.inboundShipmentSubmitted(submitted));
        kafka.send(TestEventListener.MULTI_TOPIC, "s", CloudEvents.inboundEvent(cancelled, CANCELLED, "{\"reason\":\"r1\"}"));
        kafka.send(TestEventListener.MULTI_TOPIC, "s",
                CloudEvents.inboundEvent(received, "inbound.InboundShipmentReceived.v1", "{\"packages\":2}"));

        await().atMost(Duration.ofSeconds(30)).until(() ->
                processedCount(submitted) + processedCount(cancelled) + processedCount(received) == 3);

        assertThat(listener.multiHandled).containsExactlyInAnyOrder(SUBMITTED + ":1", CANCELLED + ":r1");
    }

    @Test
    void typedListener_ignoresOtherTypesOnTheTopic_withoutDeadLettering() {
        UUID other = UUID.randomUUID();
        UUID ours = UUID.randomUUID();
        // no "lines": mapping this to ShipmentData would dead-letter it, so only the type check can save it
        String ignored = CloudEvents.inboundEvent(other, "inbound.InboundShipmentReceived.v1", "{\"packages\":2}");
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TestEventListener.MAPPED_TOPIC + ".dlt")) {
            kafka.send(TestEventListener.MAPPED_TOPIC, "s", ignored);
            kafka.send(TestEventListener.MAPPED_TOPIC, "s", CloudEvents.inboundShipmentSubmitted(ours));
            await().atMost(Duration.ofSeconds(30)).until(() -> listener.handledEventIds.contains(ours.toString()));

            var deadLettered = new ArrayList<org.apache.kafka.clients.consumer.ConsumerRecord<String, String>>();
            for (int i = 0; i < 3; i++) {
                deadLettered.addAll(KafkaTestSupport.poll(dlt, 1, Duration.ofSeconds(2)));
            }
            assertThat(deadLettered).noneMatch(r -> ignored.equals(r.value()));
        }
        assertThat(listener.handledEventIds).doesNotContain(other.toString());
        assertThat(listener.deliveries.get(ignored)).hasValue(1);
        assertThat(processedCount(other)).isZero();
    }

    @Test
    void missingRequiredField_isDeadLetteredAfterOneDelivery() {
        String message = CloudEvents.inboundEvent(UUID.randomUUID(), SUBMITTED, "{\"note\":\"no lines\"}");
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TestEventListener.MAPPED_TOPIC + ".dlt")) {
            kafka.send(TestEventListener.MAPPED_TOPIC, "m", message);
            awaitDeadLetter(dlt, message);
        }
        assertThat(listener.deliveries.get(message)).hasValue(1);
    }

    @Test
    void deadLetteredRecord_isLoggedOnceAtErrorWithKeyTraceAndCauseButWithoutPayloadOrMessage() {
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        var root = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        root.addAppender(appender);
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        // Jackson quotes the rejected enum value in its message: the marker must never reach the log
        String message = CloudEvents.inboundEvent(UUID.randomUUID(), SUBMITTED,
                "{\"lines\":[{\"trackingMode\":\"Jane Doe\"}]}");
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TestEventListener.MAPPED_TOPIC + ".dlt")) {
            var record = new org.apache.kafka.clients.producer.ProducerRecord<String, String>(
                    TestEventListener.MAPPED_TOPIC, "shipment-42", message);
            record.headers().add("traceparent",
                    ("00-" + traceId + "-00f067aa0ba902b7-01").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            kafka.send(record);
            awaitDeadLetter(dlt, message);
        } finally {
            root.detachAppender(appender);
        }
        var errors = appender.list.stream()
                .filter(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR).toList();
        assertThat(errors).hasSize(1);
        var line = errors.getFirst();
        assertThat(line.getFormattedMessage()).contains("Dead-lettering", "key=shipment-42",
                "cause=NonRetryableEventException").doesNotContain("Jane").doesNotContain("HOLOGRAM");
        assertThat(line.getMDCPropertyMap()).containsEntry("traceId", traceId)
                .containsEntry("spanId", "00f067aa0ba902b7");
    }

    @Test
    void missingRequiredFieldIsDistinguishableFromABug_inTheLoggedCause() {
        var appender = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        appender.start();
        var root = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        root.addAppender(appender);
        String message = CloudEvents.inboundEvent(UUID.randomUUID(), SUBMITTED, "{\"note\":\"x\"}");
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TestEventListener.MAPPED_TOPIC + ".dlt")) {
            kafka.send(TestEventListener.MAPPED_TOPIC, "k", message);
            awaitDeadLetter(dlt, message);
        } finally {
            root.detachAppender(appender);
        }
        var errors = appender.list.stream()
                .filter(e -> e.getLevel() == ch.qos.logback.classic.Level.ERROR).toList();
        assertThat(errors).hasSize(1);
        assertThat(errors.getFirst().getFormattedMessage()).contains("cause=NonRetryableEventException")
                .doesNotContain("cause=NullPointerException");
    }

    @Test
    void typedHandle_malformedEventTypeName_isRejected() {
        String json = CloudEvents.inboundShipmentSubmitted(UUID.randomUUID());

        assertThatThrownBy(() -> inbox.handle("topic", json, "InboundShipmentSubmitted",
                TestEventListener.ShipmentData.class, (e, d) -> { }))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void jacksonIoError_isStillRetried() {
        String message = "io " + UUID.randomUUID();
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TestEventListener.IO_TOPIC + ".dlt")) {
            kafka.send(TestEventListener.IO_TOPIC, "i", message);
            awaitDeadLetter(dlt, message);
        }
        assertThat(listener.deliveries.get(message)).hasValue(3);
    }

    @Test
    void unmappableData_isDeadLetteredWithoutRetries() {
        String message = CloudEvents.inboundShipmentSubmitted(UUID.randomUUID()).replace("QUANTITY", "HOLOGRAM");
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TestEventListener.MAPPED_TOPIC + ".dlt")) {
            kafka.send(TestEventListener.MAPPED_TOPIC, "m", message);
            awaitDeadLetter(dlt, message);
        }
        assertThat(listener.deliveries.get(message)).hasValue(1);
    }

    @Test
    void unwrappedMappingError_isDeadLetteredWithoutRetries() {
        String message = "unwrapped " + UUID.randomUUID();
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TestEventListener.UNWRAPPED_TOPIC + ".dlt")) {
            kafka.send(TestEventListener.UNWRAPPED_TOPIC, "u", message);
            awaitDeadLetter(dlt, message);
        }
        assertThat(listener.deliveries.get(message)).hasValue(1);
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
