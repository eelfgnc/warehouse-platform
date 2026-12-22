package com.wfp.seller.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wfp.seller.common.error.ApiException;
import com.wfp.seller.support.IntegrationTestBase;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

class IdempotencyServiceIntegrationTest extends IntegrationTestBase {

    @Autowired IdempotencyService service;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate tx;

    private final UUID caller = UUID.randomUUID();
    private final String key = UUID.randomUUID().toString();
    private static final String HASH = "a".repeat(64);

    private void complete() {
        tx.executeWithoutResult(s -> service.complete(caller, key, 201, "{\"id\":\"a-1\"}", "/api/v1/seller-applications/a-1"));
    }

    @Test
    void firstRequestProceeds_thenReplayReturnsTheStoredResponse() {
        assertThat(service.begin(caller, key, "submitSellerApplication", HASH)).isInstanceOf(IdempotencyDecision.Proceed.class);
        complete();

        var decision = service.begin(caller, key, "submitSellerApplication", HASH);

        assertThat(decision).isEqualTo(new IdempotencyDecision.Replay(201, "{\"id\": \"a-1\"}", "/api/v1/seller-applications/a-1"));
    }

    @Test
    void sameKeyWithDifferentRequest_isRejectedWith422() {
        service.begin(caller, key, "submitSellerApplication", HASH);

        assertThatThrownBy(() -> service.begin(caller, key, "submitSellerApplication", "b".repeat(64)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(e.code()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
                });
    }

    @Test
    void sameKeyWhileInProgress_isRejectedWith409() {
        service.begin(caller, key, "submitSellerApplication", HASH);

        assertThatThrownBy(() -> service.begin(caller, key, "submitSellerApplication", HASH))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.code()).isEqualTo("IDEMPOTENCY_KEY_IN_PROGRESS");
                });
    }

    @Test
    void abandonedInProgressRow_isTakenOverAfter60Seconds() {
        service.begin(caller, key, "submitSellerApplication", HASH);
        age("created_at", "2 minutes");

        assertThat(service.begin(caller, key, "submitSellerApplication", HASH)).isInstanceOf(IdempotencyDecision.Proceed.class);
    }

    @Test
    void abandon_releasesTheKeyForARetry() {
        service.begin(caller, key, "submitSellerApplication", HASH);
        service.abandon(caller, key);

        assertThat(service.begin(caller, key, "submitSellerApplication", HASH)).isInstanceOf(IdempotencyDecision.Proceed.class);
    }

    @Test
    void keysAreScopedPerCaller() {
        service.begin(caller, key, "submitSellerApplication", HASH);

        assertThat(service.begin(UUID.randomUUID(), key, "submitSellerApplication", HASH))
                .isInstanceOf(IdempotencyDecision.Proceed.class);
    }

    @Test
    void expiredRecordDoesNotBlockTheKey() {
        service.begin(caller, key, "submitSellerApplication", HASH);
        complete();
        age("expires_at", "1 minute");

        assertThat(service.begin(caller, key, "submitSellerApplication", HASH)).isInstanceOf(IdempotencyDecision.Proceed.class);
    }

    @Test
    void recordIsKeptFor24Hours() {
        Instant before = Instant.now();
        service.begin(caller, key, "submitSellerApplication", HASH);

        Instant expiresAt = jdbc.sql("SELECT expires_at FROM idempotency_record WHERE caller_id = ? AND idempotency_key = ?")
                .params(caller, key).query((rs, i) -> rs.getTimestamp(1).toInstant()).single();
        assertThat(expiresAt).isBetween(before.plusSeconds(24 * 3600 - 5), before.plusSeconds(24 * 3600 + 5));
    }

    @Test
    void completingAnUnclaimedKey_fails() {
        assertThatThrownBy(this::complete).isInstanceOf(IllegalStateException.class);
    }

    private void age(String column, String interval) {
        jdbc.sql("UPDATE idempotency_record SET " + column + " = now() - interval '" + interval
                + "' WHERE caller_id = ? AND idempotency_key = ?").params(caller, key).update();
    }

    @Test
    void invalidKeys_areRejectedWith400BeforeTouchingTheDatabase() {
        for (String bad : new String[] {"", " ", "x".repeat(65), "not-a-uuid"}) {
            assertThatThrownBy(() -> service.begin(caller, bad, "submitSellerApplication", HASH))
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(e.code()).isEqualTo("VALIDATION_FAILED");
                        assertThat(e.errors().getFirst().field()).isEqualTo("Idempotency-Key");
                    });
        }
    }
}
