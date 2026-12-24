package com.wfp.fulfillment.common.outbox;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    /**
     * Transaction-scoped advisory lock that makes the relay a singleton: only one instance publishes at a time,
     * so later events of an aggregate can never overtake earlier ones. Released at commit or rollback.
     */
    @Query(value = "SELECT pg_try_advisory_xact_lock(:key)", nativeQuery = true)
    boolean tryRelayLock(long key);

    /** Pending rows in publish order. Must run inside a transaction, after {@link #tryRelayLock}. */
    @Query(value = "SELECT * FROM outbox_event WHERE sent_at IS NULL ORDER BY seq LIMIT :limit FOR UPDATE SKIP LOCKED",
            nativeQuery = true)
    List<OutboxEvent> lockPending(int limit);
}
