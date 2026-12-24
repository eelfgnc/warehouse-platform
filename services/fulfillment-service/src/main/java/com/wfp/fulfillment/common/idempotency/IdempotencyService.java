package com.wfp.fulfillment.common.idempotency;

import com.wfp.fulfillment.common.error.ApiException;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code Idempotency-Key} handling (api-conventions section 7, ADR-0018 6.3). Scope is caller {@code sub} + key.
 *
 * <p>Endpoints should use {@link #execute}, which encapsulates the whole protocol:
 * <pre>{@code
 * return idempotency.execute(user.userId(), key, "createFulfillmentOrder", hasher.hash("createFulfillmentOrder", path, body),
 *         () -> ResponseEntity.created(location).body(adjustmentService.create(request)));
 * }</pre>
 * The lower-level {@link #begin} / {@link #complete} / {@link #abandon} are public for special flows.
 */
@Service
public class IdempotencyService {

    static final Duration RETENTION = Duration.ofHours(24);
    static final Duration ABANDONED_AFTER = Duration.ofSeconds(60);
    static final int MAX_KEY_LENGTH = 64;
    public static final String HEADER = "Idempotency-Key";

    private final JdbcClient jdbc;
    private final Clock clock;
    private final JsonMapper json;
    private final TransactionTemplate business;
    private final TransactionTemplate requiresNew;

    public IdempotencyService(JdbcClient jdbc, Clock clock, JsonMapper json, PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.json = json;
        this.business = new TransactionTemplate(txManager);
        this.requiresNew = new TransactionTemplate(txManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Runs {@code operation} at most once per caller and key. {@code key} may be null where the header is optional
     * (the operation then simply runs). The operation runs in a transaction together with storing its response;
     * only 2xx responses are stored. A returned non-2xx response rolls the operation back (throwing an {@code ApiException} does the same). A replay returns the stored status, JSON body and {@code Location}.
     */
    public ResponseEntity<?> execute(UUID callerId, String key, String operation, String requestHash,
                                     Supplier<ResponseEntity<?>> operationBody) {
        return execute(callerId, key, operation, requestHash, operationBody, UnaryOperator.identity());
    }

    /**
     * Like {@link #execute(UUID, String, String, String, Supplier)}, but {@code storedBody} maps the response body to
     * what is stored (and therefore replayed). Use it to leave secrets out (ADR-0018 6.3), for example the temporary
     * password of a new staff account: the first response contains it, a replay does not.
     */
    public ResponseEntity<?> execute(UUID callerId, String key, String operation, String requestHash,
                                     Supplier<ResponseEntity<?>> operationBody, UnaryOperator<Object> storedBody) {
        if (key == null) {
            return business.execute(status -> operationBody.get());
        }
        return claimed(callerId, key, operation, requestHash, () -> null, nothing -> operationBody.get(), storedBody);
    }

    /**
     * For an operation that calls another service first: {@code check} runs after the key is claimed but outside any
     * transaction (ADR-0018 6.3), then {@code operationBody} gets its result and runs as in
     * {@link #execute(UUID, String, String, String, Supplier)}. The key is required, and released if either fails.
     */
    public <T> ResponseEntity<?> executeAfter(UUID callerId, String key, String operation, String requestHash,
                                         Supplier<T> check, Function<T, ResponseEntity<?>> operationBody) {
        return claimed(callerId, key, operation, requestHash, check, operationBody, UnaryOperator.identity());
    }

    private <T> ResponseEntity<?> claimed(UUID callerId, String key, String operation, String requestHash,
                                          Supplier<T> check, Function<T, ResponseEntity<?>> operationBody,
                                          UnaryOperator<Object> storedBody) {
        switch (begin(callerId, key, operation, requestHash)) {
            case IdempotencyDecision.Replay replay -> {
                return replay(replay);
            }
            case IdempotencyDecision.Proceed proceed -> {
                // fall through to run the operation
            }
        }
        boolean stored = false;
        try {
            T checked = check.get();
            ResponseEntity<?> response = business.execute(status -> {
                ResponseEntity<?> result = operationBody.apply(checked);
                if (!result.getStatusCode().is2xxSuccessful()) {
                    status.setRollbackOnly(); // a returned 4xx/5xx must not commit the writes made before it
                }
                if (result.getStatusCode().is2xxSuccessful()) {
                    String location = result.getHeaders().getLocation() == null ? null
                            : result.getHeaders().getLocation().toString();
                    complete(callerId, key, result.getStatusCode().value(),
                            result.getBody() == null ? null : json.writeValueAsString(storedBody.apply(result.getBody())), location);
                }
                return result;
            });
            stored = response != null && response.getStatusCode().is2xxSuccessful();
            return response;
        } finally {
            if (!stored) {
                abandon(callerId, key); // 4xx/5xx or exception: let the client retry with the same key
            }
        }
    }

    private static ResponseEntity<?> replay(IdempotencyDecision.Replay replay) {
        var builder = ResponseEntity.status(HttpStatusCode.valueOf(replay.status()));
        if (replay.location() != null) {
            builder.location(URI.create(replay.location()));
        }
        if (replay.body() == null) {
            return builder.build();
        }
        return builder.contentType(MediaType.APPLICATION_JSON).body(replay.body());
    }

    public IdempotencyDecision begin(UUID callerId, String key, String operation, String requestHash) {
        validateKey(key);
        return requiresNew.execute(status -> claim(callerId, key, operation, requestHash));
    }

    /** The header must be a UUID of at most 64 characters (ADR-0018 6.3); anything else is a 400, never a database error. */
    static void validateKey(String key) {
        if (key == null || key.isBlank()) {
            throw ApiException.invalidParameter(HEADER, "REQUIRED", "must not be blank");
        }
        if (key.length() > MAX_KEY_LENGTH) {
            throw ApiException.invalidParameter(HEADER, "SIZE", "must be at most " + MAX_KEY_LENGTH + " characters");
        }
        try {
            UUID.fromString(key);
        } catch (IllegalArgumentException e) {
            throw ApiException.invalidParameter(HEADER, "INVALID_FORMAT", "must be a UUID");
        }
    }

    private IdempotencyDecision claim(UUID callerId, String key, String operation, String requestHash) {
        Instant now = clock.instant();
        // An expired row that the cleanup job has not removed yet must not block the key.
        jdbc.sql("DELETE FROM idempotency_record WHERE caller_id = ? AND idempotency_key = ? AND expires_at < ?")
                .params(callerId, key, Timestamp.from(now)).update();

        int claimed = jdbc.sql("""
                        INSERT INTO idempotency_record (caller_id, idempotency_key, operation, request_hash, created_at, expires_at)
                        VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (caller_id, idempotency_key) DO NOTHING
                        """)
                .params(callerId, key, operation, requestHash, Timestamp.from(now), Timestamp.from(now.plus(RETENTION)))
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
            return claim(callerId, key, operation, requestHash);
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
                    .params(Timestamp.from(now), Timestamp.from(now.plus(RETENTION)), callerId, key,
                            Timestamp.from(row.createdAt()))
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
                .params(responseStatus, responseBody, location, Timestamp.from(clock.instant()), callerId, key)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("Idempotency key was not claimed before completion");
        }
    }

    /** Releases the key after a 4xx/5xx so a retry with the same key can run again. */
    public void abandon(UUID callerId, String key) {
        requiresNew.executeWithoutResult(status -> jdbc.sql(
                        "DELETE FROM idempotency_record WHERE caller_id = ? AND idempotency_key = ? AND status = 'IN_PROGRESS'")
                .params(callerId, key).update());
    }

    private record Existing(String requestHash, String status, int responseStatus, String responseBody,
                            String responseLocation, Instant createdAt) {
    }
}
