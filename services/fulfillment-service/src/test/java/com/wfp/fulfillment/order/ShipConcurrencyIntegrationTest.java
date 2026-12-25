package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The races of shipping (UC-FULFILLMENT-012). A second connection holds the order row, so that every competitor has
 * read the old state and waits at its write before any of them can commit.
 */
class ShipConcurrencyIntegrationTest extends ShipTestBase {

    private final ExecutorService threads = Executors.newFixedThreadPool(2);

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    /** E4: two workers enter their own tracking number; one is stored, the other worker is told. */
    @Test
    void ofTwoWorkersOneShipsTheOrder() throws Exception {
        Ready order = packed();
        String other = staff(UUID.randomUUID(), "WAREHOUSE_WORKER", warehouseId);
        Map<String, Object> otherBody = shipment();
        otherBody.put("trackingNumber", "TRK-456");
        Future<Result> first;
        Future<Result> second;
        try (Connection blocker = lock(order.id())) {
            first = threads.submit(() -> ship(order.id(), shipment()));
            second = threads.submit(() -> ship(other, order.id(), UUID.randomUUID().toString(), otherBody));
            awaitBlocked(2);
            blocker.commit();
        }
        List<Result> results = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

        assertThat(results).extracting(Result::status).containsExactlyInAnyOrder(200, 409);
        assertThat(results).filteredOn(r -> r.status() == 409).singleElement()
                .satisfies(r -> assertProblem(r, 409, "CONCURRENT_MODIFICATION"));
        assertThat(row(order.id())).containsEntry("tracking_number",
                results.getFirst().status() == 200 ? "TRK-123" : "TRK-456");
        assertThat(published(order.id(), SHIPPED)).hasSize(1);
        assertThat(audited(order.id(), SHIP_AUDIT)).hasSize(1);
    }

    /** E5: the same request sent again while the first one is still running. */
    @Test
    void aRepeatDuringTheFirstRequestIsRefused() throws Exception {
        Ready order = packed();
        String key = UUID.randomUUID().toString();
        Future<Result> first;
        try (Connection blocker = lock(order.id())) {
            first = threads.submit(() -> ship(worker, order.id(), key, shipment()));
            awaitBlocked(1);
            assertProblem(ship(worker, order.id(), key, shipment()), 409, "IDEMPOTENCY_KEY_IN_PROGRESS");
            blocker.commit();
        }

        assertThat(first.get(30, TimeUnit.SECONDS).status()).isEqualTo(200);
        assertThat(published(order.id(), SHIPPED)).hasSize(1);
    }

    private static Connection lock(UUID orderId) throws SQLException {
        Connection connection = openConnection();
        connection.setAutoCommit(false);
        try (PreparedStatement statement =
                     connection.prepareStatement("SELECT id FROM fulfillment_order WHERE id = ? FOR UPDATE")) {
            statement.setObject(1, orderId);
            statement.executeQuery();
        }
        return connection;
    }

    private void awaitBlocked(int sessions) {
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.sql("""
                SELECT count(*) FROM pg_stat_activity
                WHERE datname = current_database() AND wait_event_type = 'Lock'
                """).query(Integer.class).single() == sessions);
    }
}
