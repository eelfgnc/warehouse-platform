package com.wfp.fulfillment.common.retention;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.fulfillment.support.IntegrationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class RetentionJobIntegrationTest extends IntegrationTestBase {

    @Autowired RetentionJob job;
    @Autowired JdbcClient jdbc;

    private void outbox(String suffix, String sentAt) {
        jdbc.sql("""
                INSERT INTO outbox_event (event_id, topic, message_key, event_type, subject, payload, sent_at)
                VALUES (?, 'retention.test', ?, 't', 's', '{}'::jsonb, %s)
                """.formatted(sentAt)).params(UUID.randomUUID(), suffix).update();
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    @Test
    void purgesOnlyRowsPastTheirRetention() {
        outbox("old-sent", "now() - interval '8 days'");
        outbox("recent-sent", "now() - interval '6 days'");
        outbox("pending", "NULL");
        jdbc.sql("INSERT INTO processed_event (event_id, event_type, topic, processed_at) VALUES (?, 't', 'retention.test', now() - interval '31 days')")
                .param(UUID.randomUUID()).update();
        jdbc.sql("INSERT INTO processed_event (event_id, event_type, topic, processed_at) VALUES (?, 't', 'retention.test', now() - interval '29 days')")
                .param(UUID.randomUUID()).update();
        jdbc.sql("INSERT INTO idempotency_record (caller_id, idempotency_key, operation, request_hash, expires_at) VALUES (?, 'expired', 'op', ?, now() - interval '1 minute')")
                .params(UUID.randomUUID(), "a".repeat(64)).update();
        jdbc.sql("INSERT INTO idempotency_record (caller_id, idempotency_key, operation, request_hash, expires_at) VALUES (?, 'live', 'op', ?, now() + interval '1 hour')")
                .params(UUID.randomUUID(), "a".repeat(64)).update();

        job.purge();

        assertThat(count("SELECT count(*) FROM outbox_event WHERE topic = 'retention.test' AND message_key = 'old-sent'")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_event WHERE topic = 'retention.test' AND message_key IN ('recent-sent','pending')")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM processed_event WHERE topic = 'retention.test'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM idempotency_record WHERE idempotency_key = 'expired'")).isZero();
        assertThat(count("SELECT count(*) FROM idempotency_record WHERE idempotency_key = 'live'")).isEqualTo(1);
    }
}
