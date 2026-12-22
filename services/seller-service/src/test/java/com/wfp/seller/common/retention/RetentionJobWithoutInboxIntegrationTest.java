package com.wfp.seller.common.retention;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.seller.support.IntegrationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The purge on the production schema of seller-service, which has no inbox table. */
class RetentionJobWithoutInboxIntegrationTest extends IntegrationTestBase {

    @Autowired RetentionJob job;
    @Autowired JdbcClient jdbc;

    @Test
    void purgesOutboxAndIdempotencyRows_withoutAnInboxTable() {
        jdbc.sql("""
                INSERT INTO outbox_event (event_id, topic, message_key, event_type, subject, payload, sent_at)
                VALUES (?, 'retention.noinbox', 'old-sent', 't', 's', '{}'::jsonb, now() - interval '8 days')
                """).param(UUID.randomUUID()).update();
        jdbc.sql("""
                INSERT INTO idempotency_record (caller_id, idempotency_key, operation, request_hash, expires_at)
                VALUES (?, 'expired-noinbox', 'op', ?, now() - interval '1 minute')
                """).params(UUID.randomUUID(), "a".repeat(64)).update();

        job.purge();

        assertThat(jdbc.sql("SELECT to_regclass('processed_event') IS NULL").query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE topic = 'retention.noinbox'")
                .query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM idempotency_record WHERE idempotency_key = 'expired-noinbox'")
                .query(Long.class).single()).isZero();
    }
}
