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

class IdempotentConsumerIntegrationTest extends IntegrationTestBase {

    @Autowired IdempotentConsumer inbox;
    @Autowired JdbcClient jdbc;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired TestEventListener listener;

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

    @Test
    void poisonMessage_isRetriedThenSentToTheDeadLetterTopic() {
        try (var dlt = KafkaTestSupport.consumer(kafkaBootstrapServers(), TestEventListener.TOPIC + ".dlt")) {
            kafka.send(TestEventListener.TOPIC, "poison", "this is not a cloud event");

            var records = KafkaTestSupport.poll(dlt, 1, Duration.ofSeconds(30));

            assertThat(records).hasSize(1);
            assertThat(records.getFirst().value()).isEqualTo("this is not a cloud event");
        }
    }
}
