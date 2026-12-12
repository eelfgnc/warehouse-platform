package com.wfp.catalog.common.idempotency;

import com.wfp.catalog.common.error.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code Idempotency-Key} handling (api-conventions section 7, ADR-0018 6.3). Scope is caller {@code sub} + key.
 *
 * <p>Usage in a POST handler: {@link #begin} first (own short transaction, so concurrent callers see the claim);
 * on {@link IdempotencyDecision.Replay} return the stored response; on {@link IdempotencyDecision.Proceed}
 * run the business transaction, which calls {@link #complete} with its 2xx response as its last step; if the
 * operation ends with a 4xx/5xx, call {@link #abandon} so the client can fix the request and retry.
 */
@Service
public class IdempotencyService {

    static final Duration RETENTION = Duration.ofHours(24);
    static final Duration ABANDONED_AFTER = Duration.ofSeconds(60);

    private final JdbcClient jdbc;
    private final Clock clock;

    public IdempotencyService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public IdempotencyDecision begin(UUID callerId, String key, String operation, String requestHash) {
        Instant now = clock.instant();
        // An expired row that the cleanup job has not removed yet must not block the key.
        jdbc.sql("DELETE FROM idempotency_record WHERE caller_id = ? AND idempotency_key = ? AND expires_at < ?")
                .params(callerId, key, java.sql.Timestamp.from(now)).update();

        int claimed = jdbc.sql("""
                        INSERT INTO idempotency_record (caller_id, idempotency_key, operation, request_hash, created_at, expires_at)
                        VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (caller_id, idempotency_key) DO NOTHING
                        """)
                .params(callerId, key, operation, requestHash, java.sql.Timestamp.from(now),
                        java.sql.Timestamp.from(now.plus(RETENTION)))
                .update();
        if (claimed == 1) {
            return new IdempotencyDecision.Proceed();
        }

        Optional<Existing> existing = jdbc.sql("""
                        SELECT request_hash, status, response_status, response_body::text AS response_body,
                               response_location, created_at
                        FROM idempotency_record WHERE caller_id = ? AND idempotency_key = ?
                        """)
                .params(callerId, key)
                .query((rs, i) -> new Existing(rs.getString("request_hash").trim(), rs.getString("status"),
                        rs.getInt("response_status"), rs.getString("response_body"),
                        rs.getString("response_location"), rs.getTimestamp("created_at").toInstant()))
                .optional();
        if (existing.isEmpty()) { // deleted concurrently (4xx/5xx): claim again
            return begin(callerId, key, operation, requestHash);
        }
        Existing row = existing.get();
        if (!row.requestHash().equals(requestHash)) {
            throw ApiException.unprocessable("IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used with a different request.");
        }
        if ("COMPLETED".equals(row.status())) {
            return new IdempotencyDecision.Replay(row.responseStatus(), row.responseBody(), row.responseLocation());
        }
        if (row.createdAt().isBefore(now.minus(ABANDONED_AFTER))) {
            int takenOver = jdbc.sql("""
                            UPDATE idempotency_record SET created_at = ?, expires_at = ?
                            WHERE caller_id = ? AND idempotency_key = ? AND status = 'IN_PROGRESS' AND created_at = ?
                            """)
                    .params(java.sql.Timestamp.from(now), java.sql.Timestamp.from(now.plus(RETENTION)), callerId, key,
                            java.sql.Timestamp.from(row.createdAt()))
                    .update();
            if (takenOver == 1) {
                return new IdempotencyDecision.Proceed();
            }
        }
        throw ApiException.conflict("IDEMPOTENCY_KEY_IN_PROGRESS",
                "A request with this Idempotency-Key is still being processed.");
    }

    /** Stores the 2xx response; call it in the same transaction as the business change. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void complete(UUID callerId, String key, int responseStatus, String responseBody, String location) {
        int updated = jdbc.sql("""
                        UPDATE idempotency_record
                        SET status = 'COMPLETED', response_status = ?, response_body = ?::jsonb,
                            response_location = ?, completed_at = ?
                        WHERE caller_id = ? AND idempotency_key = ? AND status = 'IN_PROGRESS'
                        """)
                .params(responseStatus, responseBody, location, java.sql.Timestamp.from(clock.instant()), callerId, key)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Idempotency key was not claimed before completion");
        }
    }

    /** Releases the key after a 4xx/5xx so a retry with the same key can run again. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void abandon(UUID callerId, String key) {
        jdbc.sql("DELETE FROM idempotency_record WHERE caller_id = ? AND idempotency_key = ? AND status = 'IN_PROGRESS'")
                .params(callerId, key).update();
    }

    private record Existing(String requestHash, String status, int responseStatus, String responseBody,
                            String responseLocation, Instant createdAt) {
    }
}
