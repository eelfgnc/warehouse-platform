package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * The races of the reservation, with real parallel transactions on PostgreSQL. A second connection holds the order
 * row, so that every competitor has read the old state and waits at its write before any of them can commit.
 */
class ReservationConcurrencyIntegrationTest extends ReservationTestBase {

    @Autowired KafkaTemplate<Object, Object> kafka;

    private final ExecutorService threads = Executors.newFixedThreadPool(2);

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    @Test
    void ofTwoParallelRetriesOneStartsAnAttempt() throws Exception {
        Placed order = onHold();
        Future<Result> first;
        Future<Result> second;
        try (Connection blocker = lock(order.id())) {
            first = threads.submit(() -> retry(seller, order.id(), 1));
            second = threads.submit(() -> retry(seller, order.id(), 1));
            awaitBlocked(2);
            blocker.commit();
        }
        List<Result> results = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

        assertThat(results).extracting(Result::status).containsExactlyInAnyOrder(200, 409);
        assertThat(results).filteredOn(r -> r.status() == 409).singleElement()
                .satisfies(r -> assertThat(r.body().get("code").asString()).isEqualTo("CONCURRENT_MODIFICATION"));
        assertThat(row(order.id())).containsEntry("reservation_attempts", 2).containsEntry("version", 2L);
        assertThat(published(order.id(), RETRIED)).hasSize(1);
        assertThat(audited(order.id(), "RESERVATION_RETRIED")).hasSize(1);
    }

    @Test
    void aCancellationThatCommitsFirstBeatsTheRetry() throws Exception {
        Placed order = onHold();
        Future<Result> retried;
        try (Connection cancellation = cancel(order.id(), "ON_HOLD")) {
            retried = threads.submit(() -> retry(seller, order.id(), 1));
            awaitBlocked(1);
            cancellation.commit();
        }

        assertThat(retried.get(30, TimeUnit.SECONDS).status()).isEqualTo(409);
        assertThat(status(order.id())).isEqualTo("CANCELLED");
        assertThat(published(order.id(), RETRIED)).isEmpty();
        assertThat(audited(order.id(), "RESERVATION_RETRIED")).isEmpty();
    }

    /** UC-005 E3 and UC-006 E2: the handler loses against the command, is retried and then ignores the result. */
    @ParameterizedTest
    @ValueSource(strings = {RESERVED, FAILED})
    void aCancellationThatCommitsWhileAResultIsAppliedWins(String type) throws Exception {
        Placed order = placed(2);
        UUID eventId = UUID.randomUUID();
        String data = type.equals(RESERVED) ? reserved(order) : failed(order);
        try (Connection cancellation = cancel(order.id(), "AWAITING_RESERVATION")) {
            kafka.send(ReservationListener.TOPIC, order.id().toString(), envelope(eventId, type, order.id(), data))
                    .join();
            awaitBlocked(1);
            cancellation.commit();
        }
        await().atMost(Duration.ofSeconds(30)).until(() -> processed(eventId) == 1);

        assertThat(status(order.id())).isEqualTo("CANCELLED");
        assertThat(allocations(order.id())).isZero();
        assertThat(published(order.id(), READY)).isEmpty();
        assertThat(published(order.id(), PUT_ON_HOLD)).isEmpty();
        assertThat(audited(order.id(), "FULFILLMENT_ORDER_PUT_ON_HOLD")).isEmpty();
    }

    /** A rebalance can hand the same record to two consumers: the second waits at the inbox row and is skipped. */
    @Test
    void theSameResultDeliveredTwiceAtOnceIsAppliedOnce() throws Exception {
        Placed order = placed(2);
        String event = envelope(UUID.randomUUID(), RESERVED, order.id(), reserved(order));
        Future<?> first;
        Future<?> second;
        try (Connection blocker = lock(order.id())) {
            first = threads.submit(() -> listener.onReservationEvent(event));
            second = threads.submit(() -> listener.onReservationEvent(event));
            awaitBlocked(2);
            blocker.commit();
        }
        first.get(30, TimeUnit.SECONDS);
        second.get(30, TimeUnit.SECONDS);

        assertThat(allocations(order.id())).isEqualTo(1);
        assertThat(published(order.id(), READY)).hasSize(1);
        assertThat(version(order.id())).isEqualTo(1);
    }

    /** Two different results of one order cannot both be applied, whatever produced them. */
    @Test
    void ofTwoParallelResultsOneIsRejectedByTheVersion() throws Exception {
        Placed order = placed(2);
        UUID reservedId = UUID.randomUUID();
        UUID failedId = UUID.randomUUID();
        Future<?> reservedResult;
        Future<?> failedResult;
        try (Connection blocker = lock(order.id())) {
            String reserved = envelope(reservedId, RESERVED, order.id(), reserved(order));
            String failed = envelope(failedId, FAILED, order.id(), failed(order));
            reservedResult = threads.submit(() -> listener.onReservationEvent(reserved));
            awaitBlocked(1);
            failedResult = threads.submit(() -> listener.onReservationEvent(failed));
            awaitBlocked(2);
            blocker.commit();
        }
        reservedResult.get(30, TimeUnit.SECONDS);
        assertThatThrownBy(() -> failedResult.get(30, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .cause().isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(status(order.id())).isEqualTo("READY_FOR_PICKING");
        assertThat(processed(failedId)).isZero(); // rolled back, so the redelivery is looked at again
        assertThat(published(order.id(), PUT_ON_HOLD)).isEmpty();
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

    /** The uncommitted change the cancellation of #102 will make. */
    private Connection cancel(UUID orderId, String from) throws SQLException {
        Connection connection = openConnection();
        connection.setAutoCommit(false);
        try (PreparedStatement statement = connection.prepareStatement("""
                UPDATE fulfillment_order SET status = 'CANCELLED', cancelled_from_status = ?, cancelled_at = now(),
                    cancelled_by = ?, cancelled_by_role = 'SELLER', hold_reason = NULL, hold_shortages = NULL,
                    held_at = NULL, version = version + 1
                WHERE id = ?
                """)) {
            statement.setString(1, from);
            statement.setObject(2, userId);
            statement.setObject(3, orderId);
            statement.executeUpdate();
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
