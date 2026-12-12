package com.wfp.catalog.common.outbox;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    /**
     * Pending rows in publish order, locked so that a second relay instance skips them
     * (ADR-0018 6.1). Must run inside a transaction.
     */
    @Query(value = "SELECT * FROM outbox_event WHERE sent_at IS NULL ORDER BY seq LIMIT :limit FOR UPDATE SKIP LOCKED",
            nativeQuery = true)
    List<OutboxEvent> lockPending(int limit);
}
