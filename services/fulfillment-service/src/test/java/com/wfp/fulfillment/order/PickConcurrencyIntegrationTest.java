package com.wfp.fulfillment.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The races of the pick, with real parallel transactions. A second connection holds the order row, so that every
 * competitor has read the old state and waits at its write before any of them can commit.
 */
class PickConcurrencyIntegrationTest extends PickTestBase {

    private static final String CANCELLED = "fulfillment.FulfillmentOrderCancelled.v1";

    @Autowired TaskListener tasks;

    private final ExecutorService threads = Executors.newFixedThreadPool(2);

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    @Test
    void ofTwoWorkersOneConfirmsThePick() throws Exception {
        Ready order = readyToPick();
        String other = staff(UUID.randomUUID(), "WAREHOUSE_WORKER", warehouseId);
        Future<Result> first;
        Future<Result> second;
        try (Connection blocker = lock(order.id())) {
            first = threads.submit(() -> pick(order.id(), confirmation(order, 1)));
            second = threads.submit(() -> pick(other, order.id(), UUID.randomUUID().toString(),
                    confirmation(order, 1)));
            awaitBlocked(2);
            blocker.commit();
        }
        List<Result> results = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

        assertThat(results).extracting(Result::status).containsExactlyInAnyOrder(200, 409);
        assertThat(results).filteredOn(r -> r.status() == 409).singleElement()
                .satisfies(r -> assertProblem(r, 409, "CONCURRENT_MODIFICATION"));
        assertThat(published(order.id(), PICKED)).hasSize(1);
        assertThat(audited(order.id(), PICK_AUDIT)).hasSize(1);
    }

    /** The same request sent again while the first one is still running. */
    @Test
    void aRepeatDuringTheFirstRequestIsRefused() throws Exception {
        Ready order = readyToPick();
        String key = UUID.randomUUID().toString();
        Future<Result> first;
        try (Connection blocker = lock(order.id())) {
            first = threads.submit(() -> pick(worker, order.id(), key, confirmation(order, 1)));
            awaitBlocked(1);
            assertProblem(pick(worker, order.id(), key, confirmation(order, 1)), 409, "IDEMPOTENCY_KEY_IN_PROGRESS");
            blocker.commit();
        }

        assertThat(first.get(30, TimeUnit.SECONDS).status()).isEqualTo(200);
        assertThat(published(order.id(), PICKED)).hasSize(1);
    }

    /** The lock queue decides the order: the cancellation writes first. */
    @Test
    void aCancellationThatCommitsFirstBeatsThePick() throws Exception {
        Ready order = readyToPick();
        Future<Result> cancelled;
        Future<Result> picked;
        try (Connection blocker = lock(order.id())) {
            cancelled = threads.submit(() -> cancel(order.id()));
            awaitBlocked(1);
            picked = threads.submit(() -> pick(order.id(), confirmation(order, 1)));
            awaitBlocked(2);
            blocker.commit();
        }

        assertThat(cancelled.get(30, TimeUnit.SECONDS).status()).isEqualTo(200);
        assertProblem(picked.get(30, TimeUnit.SECONDS), 409, "CONCURRENT_MODIFICATION");
        assertNotPicked(order.id(), "CANCELLED", 2);
        assertThat(keysOf(workerId)).isZero();
    }

    @Test
    void aPickThatCommitsFirstBeatsTheCancellation() throws Exception {
        Ready order = readyToPick();
        Future<Result> picked;
        Future<Result> cancelled;
        try (Connection blocker = lock(order.id())) {
            picked = threads.submit(() -> pick(order.id(), confirmation(order, 1)));
            awaitBlocked(1);
            cancelled = threads.submit(() -> cancel(order.id()));
            awaitBlocked(2);
            blocker.commit();
        }

        assertThat(picked.get(30, TimeUnit.SECONDS).status()).isEqualTo(200);
        assertProblem(cancelled.get(30, TimeUnit.SECONDS), 409, "CONCURRENT_MODIFICATION");
        assertThat(status(order.id())).isEqualTo("PICKED");
        assertThat(published(order.id(), CANCELLED)).isEmpty();
    }

    /** The start of the task changes the version, so a pick based on the old one is repeated by the worker. */
    @Test
    void aTaskStartThatCommitsFirstMakesThePickStale() throws Exception {
        Ready order = readyToPick();
        String event = taskEvent(UUID.randomUUID(), task(order.id()));
        Future<?> started;
        Future<Result> picked;
        try (Connection blocker = lock(order.id())) {
            started = threads.submit(() -> tasks.onTaskEvent(event));
            awaitBlocked(1);
            picked = threads.submit(() -> pick(order.id(), confirmation(order, 1)));
            awaitBlocked(2);
            blocker.commit();
        }
        started.get(30, TimeUnit.SECONDS);

        assertProblem(picked.get(30, TimeUnit.SECONDS), 409, "CONCURRENT_MODIFICATION");
        assertNotPicked(order.id(), "PICKING", 2);
        assertThat(pick(order.id(), confirmation(order, 2)).status()).isEqualTo(200);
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

    private Result cancel(UUID orderId) throws Exception {
        var response = mvc.perform(post(ORDERS + "/" + orderId + "/cancel").header("Authorization", seller)
                .contentType("application/json").content("{\"version\":1}")).andReturn().getResponse();
        return new Result(response.getStatus(), json.readTree(response.getContentAsString()), null);
    }

    private void awaitBlocked(int sessions) {
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.sql("""
                SELECT count(*) FROM pg_stat_activity
                WHERE datname = current_database() AND wait_event_type = 'Lock'
                """).query(Integer.class).single() == sessions);
    }
}
