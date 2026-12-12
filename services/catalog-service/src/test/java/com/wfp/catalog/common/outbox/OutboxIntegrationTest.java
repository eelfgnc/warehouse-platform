package com.wfp.catalog.common.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.catalog.common.audit.AuditEventPublisher;
import com.wfp.catalog.support.IntegrationTestBase;
import com.wfp.catalog.support.KafkaTestSupport;
import java.time.Duration;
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

    private static OutboundEvent event(String topic, String key, UUID sellerId) {
        return new OutboundEvent(topic, key, "catalog.ProductCreated.v1", key, sellerId, Map.of("sku", "ABC-1"));
    }

    @Test
    void relayPublishesStoredEventExactlyOncePerRow() {
        String topic = "test.outbox." + UUID.randomUUID();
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
            assertThat(envelope.path("source").asString()).isEqualTo("/catalog-service");
            assertThat(envelope.path("type").asString()).isEqualTo("catalog.ProductCreated.v1");
            assertThat(envelope.path("subject").asString()).isEqualTo("p-1");
            assertThat(envelope.path("sellerid").asString()).isEqualTo(sellerId.toString());
            assertThat(envelope.path("datacontenttype").asString()).isEqualTo("application/json");
            assertThat(envelope.path("time").asString()).endsWith("Z");
            assertThat(envelope.path("data").path("sku").asString()).isEqualTo("ABC-1");
        }
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(jdbc.sql(
                "SELECT count(*) FROM outbox_event WHERE topic = ? AND sent_at IS NOT NULL AND attempts = 0")
                .param(topic).query(Long.class).single()).isEqualTo(2));
        assertThat(relay.publishPending()).isZero();
    }

    @Test
    void rolledBackTransactionLeavesNoEvent() {
        String topic = "test.outbox.rollback." + UUID.randomUUID();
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
        UUID productId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        try (var consumer = KafkaTestSupport.consumer(kafkaBootstrapServers(), AuditEventPublisher.TOPIC)) {
            tx.executeWithoutResult(s -> audit.recordAsSystem("TRACKING_MODE_RESTORED", "PRODUCT", productId, sellerId,
                    Map.of("restoredTo", "SERIALIZED")));

            var record = KafkaTestSupport.poll(consumer, 1, Duration.ofSeconds(20)).stream()
                    .filter(r -> productId.toString().equals(r.key())).findFirst().orElseThrow();
            JsonNode envelope = json.readTree(record.value());
            assertThat(envelope.path("type").asString()).isEqualTo("audit.AuditRecorded.v1");
            JsonNode data = envelope.path("data");
            assertThat(data.path("actorId").asString()).isEqualTo("system:catalog-service");
            assertThat(data.path("actorRoles").get(0).asString()).isEqualTo("SYSTEM");
            assertThat(data.path("sellerId").asString()).isEqualTo(sellerId.toString());
            assertThat(data.path("action").asString()).isEqualTo("TRACKING_MODE_RESTORED");
            assertThat(data.path("resourceType").asString()).isEqualTo("PRODUCT");
            assertThat(data.path("resourceId").asString()).isEqualTo(productId.toString());
            assertThat(data.path("occurredAt").asString()).endsWith("Z");
            assertThat(data.path("details").path("restoredTo").asString()).isEqualTo("SERIALIZED");
        }
    }
}
