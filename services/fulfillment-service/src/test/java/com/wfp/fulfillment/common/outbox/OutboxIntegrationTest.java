package com.wfp.fulfillment.common.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.fulfillment.common.audit.AuditEventPublisher;
import com.wfp.fulfillment.support.IntegrationTestBase;
import com.wfp.fulfillment.support.KafkaTestSupport;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class OutboxIntegrationTest extends IntegrationTestBase {

    @Autowired OutboxPublisher publisher;
    @Autowired AuditEventPublisher audit;
    @Autowired OutboxRelay relay;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcClient jdbc;
    @Autowired JsonMapper json;
    @Autowired org.springframework.kafka.core.KafkaTemplate<String, String> kafka;
    @Autowired OutboxEventRepository repository;
    @Autowired OutboxProperties properties;
    @Autowired java.time.Clock clock;

    private static String newTopic(String prefix) {
        String topic = prefix + UUID.randomUUID();
        createTopics(topic);
        return topic;
    }

    private static OutboundEvent event(String topic, String key, UUID sellerId) {
        return new OutboundEvent(topic, key, "fulfillment.FulfillmentOrderPicked.v1", key, sellerId, Map.of("reason", "SELLER_REQUEST"));
    }

    @Test
    void relayPublishesStoredEventExactlyOncePerRow() {
        String topic = newTopic("test.outbox.");
        UUID sellerId = UUID.randomUUID();
        UUID eventId = tx.execute(s -> publisher.publish(event(topic, "p-1", sellerId)));
        tx.executeWithoutResult(s -> publisher.publish(event(topic, "p-1", sellerId)));

        try (var consumer = KafkaTestSupport.consumer(kafkaBootstrapServers(), topic)) {
            var records = KafkaTestSupport.poll(consumer, 2, Duration.ofSeconds(20));
            // wait for further relay cycles: nothing may be published twice
            records.addAll(KafkaTestSupport.poll(consumer, Integer.MAX_VALUE, Duration.ofSeconds(2)));

            assertThat(records).hasSize(2);
            ConsumerRecord<String, String> first = records.getFirst();
            assertThat(first.key()).isEqualTo("p-1");
            JsonNode envelope = json.readTree(first.value());
            assertThat(envelope.path("specversion").asString()).isEqualTo("1.0");
            assertThat(envelope.path("id").asString()).isEqualTo(eventId.toString());
            assertThat(envelope.path("source").asString()).isEqualTo("/fulfillment-service");
            assertThat(envelope.path("type").asString()).isEqualTo("fulfillment.FulfillmentOrderPicked.v1");
            assertThat(envelope.path("subject").asString()).isEqualTo("p-1");
            assertThat(envelope.path("sellerid").asString()).isEqualTo(sellerId.toString());
            assertThat(envelope.path("datacontenttype").asString()).isEqualTo("application/json");
            assertThat(envelope.path("time").asString()).endsWith("Z");
            assertThat(envelope.path("data").path("reason").asString()).isEqualTo("SELLER_REQUEST");
        }
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(jdbc.sql(
                "SELECT count(*) FROM outbox_event WHERE topic = ? AND sent_at IS NOT NULL AND attempts = 0")
                .param(topic).query(Long.class).single()).isEqualTo(2));
        assertThat(relay.publishPending()).isZero();
    }

    @Test
    void relayWaitsLongerThanTheProducerKeepsTryingToDeliver() {
        var producer = kafka.getProducerFactory().getConfigurationProperties();
        long deliveryTimeout = Long.parseLong(producer.get("delivery.timeout.ms").toString());

        assertThat(properties.sendTimeout()).isGreaterThan(Duration.ofMillis(deliveryTimeout));
    }

    @Test
    void rolledBackTransactionLeavesNoEvent() {
        String topic = newTopic("test.outbox.rollback.");
        try {
            tx.executeWithoutResult(s -> {
                publisher.publish(event(topic, "p-2", null));
                throw new IllegalStateException("business failure");
            });
        } catch (IllegalStateException expected) {
            // the rollback is what is tested
        }
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE topic = ?").param(topic)
                .query(Long.class).single()).isZero();
    }

    @Test
    void publishingRequiresABusinessTransaction() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> publisher.publish(event("test.outbox.none", "p-3", null)))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }

    @Test
    void auditEventIsPublishedToAuditTopicWithTheAdr0015Shape() {
        UUID reservationId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        try (var consumer = KafkaTestSupport.consumer(kafkaBootstrapServers(), AuditEventPublisher.TOPIC)) {
            tx.executeWithoutResult(s -> audit.recordAsSystem("FULFILLMENT_ORDER_PUT_ON_HOLD", "RESERVATION", reservationId, sellerId,
                    Map.of("reason", "CANCELLED")));

            // the audit topic is shared with other tests: keep polling until the record of this test is there
            var received = new java.util.ArrayList<org.apache.kafka.clients.consumer.ConsumerRecord<String, String>>();
            await().atMost(Duration.ofSeconds(20)).until(() -> {
                received.addAll(KafkaTestSupport.poll(consumer, 1, Duration.ofSeconds(1)));
                return received.stream().anyMatch(r -> reservationId.toString().equals(r.key()));
            });
            var record = received.stream()
                    .filter(r -> reservationId.toString().equals(r.key())).findFirst().orElseThrow();
            JsonNode envelope = json.readTree(record.value());
            assertThat(envelope.path("type").asString()).isEqualTo("audit.AuditRecorded.v1");
            JsonNode data = envelope.path("data");
            assertThat(data.path("actorId").asString()).isEqualTo("system:fulfillment-service");
            assertThat(data.path("actorRoles").get(0).asString()).isEqualTo("SYSTEM");
            assertThat(data.path("sellerId").asString()).isEqualTo(sellerId.toString());
            assertThat(data.path("action").asString()).isEqualTo("FULFILLMENT_ORDER_PUT_ON_HOLD");
            assertThat(data.path("resourceType").asString()).isEqualTo("RESERVATION");
            assertThat(data.path("resourceId").asString()).isEqualTo(reservationId.toString());
            assertThat(data.path("occurredAt").asString()).endsWith("Z");
            assertThat(data.path("details").path("reason").asString()).isEqualTo("CANCELLED");
        }
    }

    @Test
    void relayCarriesTheTraceAsKafkaHeader() {
        String topic = newTopic("test.outbox.trace.");
        String traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        org.slf4j.MDC.put("traceId", traceId);
        org.slf4j.MDC.put("traceparent", "00-" + traceId + "-00f067aa0ba902b7-01");
        try {
            tx.executeWithoutResult(s -> publisher.publish(event(topic, "p-4", null)));
        } finally {
            org.slf4j.MDC.clear();
        }

        try (var consumer = KafkaTestSupport.consumer(kafkaBootstrapServers(), topic)) {
            var record = KafkaTestSupport.poll(consumer, 1, Duration.ofSeconds(20)).getFirst();
            assertThat(new String(record.headers().lastHeader("traceparent").value()))
                    .isEqualTo("00-" + traceId + "-00f067aa0ba902b7-01");
            assertThat(new String(record.headers().lastHeader("content-type").value()))
                    .isEqualTo("application/cloudevents+json");
            assertThat(json.readTree(record.value()).path("traceparent").asString())
                    .isEqualTo("00-" + traceId + "-00f067aa0ba902b7-01");
        }
    }

    @Test
    void concurrentRelaysWithSmallBatches_keepPerKeyOrderAndPublishEachRowOnce() throws Exception {
        String topic = newTopic("test.outbox.order.");
        for (int i = 0; i < 30; i++) {
            int n = i;
            tx.executeWithoutResult(s -> publisher.publish(new OutboundEvent(topic, "same-key", "x.Y.v1", "same-key", null, Map.of("n", n))));
        }
        // batch (5) smaller than the row count: without the advisory lock a second instance would skip the locked
        // rows and publish later ones first
        var small = new OutboxProperties(properties.relayDelay(), 5, properties.sendTimeout());
        var instances = List.of(new OutboxRelay(repository, kafka, small, json, clock),
                new OutboxRelay(repository, kafka, small, json, clock), new OutboxRelay(repository, kafka, small, json, clock));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(6);
        try {
            var futures = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
            for (int i = 0; i < 18; i++) {
                var instance = instances.get(i % 3);
                // instances created with new are not proxied: run each call in a transaction, as the scheduler does
                futures.add(pool.submit(() -> tx.execute(status -> instance.publishPending())));
            }
            for (var f : futures) {
                f.get();
            }
        } finally {
            pool.shutdown();
        }

        try (var consumer = KafkaTestSupport.consumer(kafkaBootstrapServers(), topic)) {
            var records = KafkaTestSupport.poll(consumer, 30, Duration.ofSeconds(30));
            records.addAll(KafkaTestSupport.poll(consumer, Integer.MAX_VALUE, Duration.ofSeconds(2)));
            // delivery is at-least-once (ADR-0006): a repeated send is legitimate, so only the first copy of each event
            // counts, as in a consumer's inbox
            var byEventId = new java.util.LinkedHashMap<String, Integer>();
            for (var record : records) {
                JsonNode envelope = json.readTree(record.value());
                byEventId.putIfAbsent(envelope.path("id").asString(), envelope.path("data").path("n").asInt());
            }
            assertThat(byEventId.values()).containsExactlyElementsOf(java.util.stream.IntStream.range(0, 30).boxed().toList());
        }
    }

    @Test
    void relayDoesNothingWhileAnotherInstanceHoldsTheRelayLock() throws Exception {
        String topic = newTopic("test.outbox.lock.");
        var acquired = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var holder = java.util.concurrent.Executors.newSingleThreadExecutor();
        var holding = holder.submit(() -> tx.execute(s -> {
            jdbc.sql("SELECT pg_advisory_xact_lock(?)").param(OutboxRelay.RELAY_LOCK_KEY).query((rs, i) -> 1).single();
            acquired.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        try {
            assertThat(acquired.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            tx.executeWithoutResult(s -> publisher.publish(event(topic, "p-lock", null)));

            // neither a direct call nor the scheduled relay may publish while the lock is held elsewhere
            assertThat(relay.publishPending()).isZero();
            java.util.concurrent.TimeUnit.MILLISECONDS.sleep(700);
            assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE topic = ? AND sent_at IS NULL").param(topic)
                    .query(Long.class).single()).isEqualTo(1);
        } finally {
            release.countDown();
            holding.get();
            holder.shutdown();
        }
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.sql(
                "SELECT count(*) FROM outbox_event WHERE topic = ? AND sent_at IS NOT NULL").param(topic)
                .query(Long.class).single()).isEqualTo(1));
    }
}
