package com.wfp.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.wfp.inventory.stock.StockRepository;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * UC-INVENTORY-014 BR-1 and BR-9 and UC-INVENTORY-015 BR-1 and BR-2 with real parallel transactions against PostgreSQL. Each thread calls the listener
 * method, so it has its own consumer transaction.
 */
class ReservationConcurrencyIntegrationTest extends ReservationTestBase {

    @Autowired ReservationListener listener;
    @Autowired StockRepository stockRepository;
    @Autowired TransactionTemplate transaction;
    @Autowired DataSource dataSource;

    private final ExecutorService threads = Executors.newFixedThreadPool(8);

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
    }

    /** Criterion 7: both orders stand at the product lock together; one gets the last units, the other fails. */
    @Test
    void twoOrdersRacingForTheLastUnitsReserveThemOnce() throws Exception {
        for (String mode : List.of("QUANTITY", "SERIALIZED")) {
            UUID product = product(UUID.randomUUID(), mode);
            UUID item = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
            UUID first = UUID.randomUUID();
            UUID second = UUID.randomUUID();

            List<Future<?>> racers = new ArrayList<>();
            try (var holder = lockProductRow(product)) {
                racers.add(submit(first, line(product, 5)));
                racers.add(submit(second, line(product, 5)));
                awaitBlocked(2);
                holder.commit();
            }
            awaitAll(racers);

            assertThat(List.of(first, second)).extracting(order -> attempts(order).getFirst().get("outcome"))
                    .containsExactlyInAnyOrder("SUCCEEDED", "FAILED");
            assertThat(item(item)).containsEntry("on_hand", 5).containsEntry("reserved", 5);
            assertThat(total(product)).containsEntry("reserved", 5).containsEntry("available", 0);
            assertThat(jdbc.sql("SELECT count(*) FROM inventory_unit WHERE product_id = ? AND status = 'RESERVED'")
                    .param(product).query(Integer.class).single()).isEqualTo(mode.equals("SERIALIZED") ? 5 : 0);
            assertConsistent(product);
        }
    }

    /** Criterion 7 and the issue: many orders, few units, never over-reserved and no unit twice. */
    @Test
    void manyOrdersNeverOverReserve() throws Exception {
        UUID product = product(UUID.randomUUID(), "SERIALIZED");
        UUID warehouse = warehouse("WH-A", "DE");
        stock(product, location(warehouse, "A-01"), 4);
        stock(product, location(warehouse, "A-02"), 3);
        List<UUID> orders = IntStream.range(0, 16).mapToObj(i -> UUID.randomUUID()).toList();

        awaitAll(submitTogether(orders.stream().map(order -> task(order, line(product, 1))).toList()));

        assertThat(orders).extracting(order -> attempts(order).getFirst().get("outcome"))
                .filteredOn("SUCCEEDED"::equals).hasSize(7);
        assertThat(total(product)).containsEntry("on_hand", 7).containsEntry("reserved", 7);
        assertThat(jdbc.sql("""
                        SELECT count(DISTINCT u.unit_id) FROM reservation_allocation_unit u
                        JOIN inventory_unit i ON i.id = u.unit_id WHERE i.product_id = ?""")
                .param(product).query(Integer.class).single()).isEqualTo(7);
        assertConsistent(product);
    }

    /** Two consumers with events of the same order (for example after a rebalance): one reservation. */
    @Test
    void theSameOrderProcessedTwiceAtOnceIsReservedOnce() throws Exception {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 10);
        UUID order = UUID.randomUUID();

        List<Future<?>> racers = new ArrayList<>();
        try (var holder = lockProductRow(product)) {
            racers.add(submit(order, line(product, 3)));
            racers.add(submit(order, line(product, 3)));
            awaitBlocked(2);
            holder.commit();
        }
        awaitAll(racers);

        assertThat(reservations(order)).hasSize(1);
        assertThat(results(order)).hasSize(1);
        assertThat(total(product)).containsEntry("reserved", 3);
    }

    /**
     * BR-9: the product rows are locked in the ascending order of PostgreSQL. While the reservation waits for the
     * lower ID, the higher one, named first in the order, is still free. The IDs differ in the top bit, where
     * {@code UUID.compareTo} would sort them the other way round.
     */
    @Test
    void locksTheProductsInAscendingIdOrder() throws Exception {
        UUID low = product(idStartingWith('0'), "QUANTITY");
        UUID high = product(idStartingWith('f'), "QUANTITY");
        UUID warehouse = warehouse("WH-A", "DE");
        stock(low, location(warehouse, "A-01"), 1);
        stock(high, location(warehouse, "A-02"), 1);
        UUID order = UUID.randomUUID();

        Future<?> reservation;
        try (var holder = lockProductRow(low)) {
            reservation = submit(order, line(high, 1), line(low, 1));
            awaitBlocked(1);
            try (var other = lockProductRow(high, "FOR UPDATE NOWAIT")) {
                other.rollback();
            }
            holder.commit();
        }
        awaitAll(List.of(reservation));

        assertThat(reservations(order)).hasSize(1);
    }

    /** E2: orders naming the same products in opposite order do not deadlock. */
    @Test
    void ordersWithOppositeLineOrderDoNotDeadlock() throws Exception {
        UUID warehouse = warehouse("WH-A", "DE");
        UUID a = product();
        UUID b = product();
        stock(a, location(warehouse, "A-01"), 100);
        stock(b, location(warehouse, "A-02"), 100);
        List<UUID> orders = IntStream.range(0, 40).mapToObj(i -> UUID.randomUUID()).toList();

        // no retry here: a deadlock would fail the future
        awaitAll(submitTogether(IntStream.range(0, orders.size())
                .mapToObj(i -> i % 2 == 0 ? task(orders.get(i), line(a, 1), line(b, 1))
                        : task(orders.get(i), line(b, 1), line(a, 1)))
                .toList()));

        assertThat(total(a)).containsEntry("reserved", 40);
        assertThat(total(b)).containsEntry("reserved", 40);
        assertConsistent(a);
        assertConsistent(b);
    }

    /** {@link StockRepository#lockProducts} with rows that do not exist yet, in opposite order. */
    @Test
    void lockProductsCreatesMissingRowsWithoutDeadlock() throws Exception {
        for (int round = 0; round < 20; round++) {
            UUID a = UUID.randomUUID();
            UUID b = UUID.randomUUID();
            awaitAll(submitTogether(List.<Runnable>of(
                    () -> transaction.executeWithoutResult(tx -> stockRepository.lockProducts(List.of(a, b), seller)),
                    () -> transaction.executeWithoutResult(tx -> stockRepository.lockProducts(List.of(b, a), seller)))));
            assertThat(jdbc.sql("SELECT count(*) FROM product_stock WHERE product_id IN (?, ?)")
                    .params(a, b).query(Integer.class).single()).isEqualTo(2);
        }
    }

    /** {@link StockRepository#lockProducts} holds the rows until the transaction ends. */
    @Test
    void lockProductsBlocksOtherWriters() throws Exception {
        UUID a = product();
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        Future<?> first = threads.submit(() -> transaction.executeWithoutResult(tx -> {
            stockRepository.lockProducts(List.of(a), seller);
            locked.countDown();
            waitFor(release);
        }));
        assertThat(locked.await(20, TimeUnit.SECONDS)).isTrue();
        Future<?> second = threads.submit(() ->
                transaction.executeWithoutResult(tx -> stockRepository.lockProducts(List.of(a), seller)));

        awaitBlocked(1);
        assertThat(second.isDone()).isFalse();
        release.countDown();
        awaitAll(List.of(first, second));
    }

    /** UC-015 BR-2: two cancel events of one order at once. Another reservation would show a second release. */
    @Test
    void twoCancelsOfTheSameOrderAtOnceReleaseOnce() throws Exception {
        for (String mode : List.of("QUANTITY", "SERIALIZED")) {
            UUID product = product(UUID.randomUUID(), mode);
            UUID item = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 10);
            UUID order = UUID.randomUUID();
            task(order, line(product, 5)).run();
            task(UUID.randomUUID(), line(product, 4)).run();

            List<Future<?>> racers = new ArrayList<>();
            try (var holder = lockProductRow(product)) {
                racers.add(threads.submit(cancel(order)));
                racers.add(threads.submit(cancel(order)));
                awaitBlocked(2);
                holder.commit();
            }
            awaitAll(racers);

            assertThat(item(item)).containsEntry("reserved", 4).containsEntry("available", 6);
            assertThat(total(product)).containsEntry("reserved", 4).containsEntry("available", 6);
            assertThat(published("inventory.reservation.events", order)).extracting(e -> e.path("type").asString())
                    .containsExactly("inventory.InventoryReserved.v1", "inventory.InventoryReservationReleased.v1");
            assertThat(jdbc.sql("SELECT count(*) FROM inventory_unit WHERE product_id = ? AND status = 'RESERVED'")
                    .param(product).query(Integer.class).single()).isEqualTo(mode.equals("SERIALIZED") ? 4 : 0);
            assertConsistent(product);
        }
    }

    /**
     * A cancel and another order for the same, fully reserved product queue at the product lock. Whoever is first
     * wins: the new order gets the released units only if the release came first.
     */
    @Test
    void aCancelRacingWithAReservationOfTheSameProductStaysConsistent() throws Exception {
        for (boolean cancelFirst : List.of(true, false)) {
            UUID product = product(UUID.randomUUID(), "SERIALIZED");
            UUID item = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
            UUID cancelled = UUID.randomUUID();
            UUID waiting = UUID.randomUUID();
            task(cancelled, line(product, 5)).run();

            List<Future<?>> racers = new ArrayList<>();
            try (var holder = lockProductRow(product)) {
                racers.add(threads.submit(cancelFirst ? cancel(cancelled) : task(waiting, line(product, 5))));
                awaitBlocked(1);
                racers.add(threads.submit(cancelFirst ? task(waiting, line(product, 5)) : cancel(cancelled)));
                awaitBlocked(2);
                holder.commit();
            }
            awaitAll(racers);

            assertThat(reservations(cancelled).getFirst()).containsEntry("status", "RELEASED");
            assertThat(attempts(waiting).getFirst()).containsEntry("outcome", cancelFirst ? "SUCCEEDED" : "FAILED");
            assertThat(item(item)).containsEntry("on_hand", 5).containsEntry("reserved", cancelFirst ? 5 : 0);
            assertThat(total(product)).containsEntry("reserved", cancelFirst ? 5 : 0);
            assertConsistent(product);
        }
    }

    /**
     * The reservation is first: it holds the order while it waits for the product, so the cancellation of the same
     * order waits for it and releases what it reserved.
     */
    @Test
    void aCancelArrivingWhileTheOrderIsBeingReservedReleasesIt() throws Exception {
        UUID product = product(UUID.randomUUID(), "SERIALIZED");
        UUID item = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        UUID order = UUID.randomUUID();

        List<Future<?>> racers = new ArrayList<>();
        try (var holder = lockProductRow(product)) {
            racers.add(submit(order, line(product, 3)));
            awaitBlocked(1);
            racers.add(threads.submit(cancel(order)));
            awaitBlocked(2);
            holder.commit();
        }
        awaitAll(racers);

        assertThat(reservations(order)).singleElement()
                .satisfies(r -> assertThat(r).containsEntry("status", "RELEASED"));
        assertThat(item(item)).containsEntry("reserved", 0);
        assertThat(total(product)).containsEntry("reserved", 0).containsEntry("available", 5);
        assertConsistent(product);
    }

    /**
     * The cancellation is first and not committed yet: its insert waits for an uncommitted row of the same order, which
     * is then rolled back. The reservation must wait for the cancellation, or it would not see it.
     */
    @Test
    void anOrderArrivingWhileItsCancellationIsBeingRecordedIsNotReserved() throws Exception {
        for (String type : List.of(CREATED, RETRIED)) {
            UUID product = product();
            UUID item = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
            UUID order = UUID.randomUUID();
            String data = orderData(order, "DE", line(product, 3));
            String message = envelope(UUID.randomUUID(), type, order,
                    type.equals(RETRIED) ? retryData(data, 2) : data);

            List<Future<?>> racers = new ArrayList<>();
            try (var holder = insertUncommittedCancellation(order)) {
                racers.add(threads.submit(cancel(order)));
                awaitBlocked(1);
                racers.add(threads.submit(() -> listener.onOrderEvent(message)));
                awaitBlocked(2);
                holder.rollback();
            }
            awaitAll(racers);

            assertThat(reservations(order)).isEmpty();
            assertThat(results(order)).isEmpty();
            assertThat(item(item)).containsEntry("reserved", 0);
            assertThat(total(product)).containsEntry("reserved", 0);
        }
    }

    /** Every order gets its created, retry and two cancel events at once: whatever comes first, no stock stays. */
    @Test
    void cancellationsAndReservationsOfTheSameOrdersAtOnceLeaveNothingReserved() throws Exception {
        for (String mode : List.of("QUANTITY", "SERIALIZED")) {
            UUID product = product(UUID.randomUUID(), mode);
            UUID item = stock(product, location(warehouse("WH-A", "DE"), "A-01"), 20);
            List<UUID> orders = IntStream.range(0, 20).mapToObj(i -> UUID.randomUUID()).toList();
            List<Runnable> tasks = new ArrayList<>();
            for (UUID order : orders) {
                String data = orderData(order, "DE", line(product, 1));
                String retry = envelope(UUID.randomUUID(), RETRIED, order, retryData(data, 2));
                tasks.add(task(order, line(product, 1)));
                tasks.add(cancel(order));
                tasks.add(() -> listener.onOrderEvent(retry));
                tasks.add(cancel(order));
            }

            awaitAll(submitTogether(tasks));

            assertThat(orders).allSatisfy(order -> assertThat(reservations(order))
                    .allSatisfy(r -> assertThat(r).containsEntry("status", "RELEASED")));
            assertThat(item(item)).containsEntry("on_hand", 20).containsEntry("reserved", 0);
            assertThat(total(product)).containsEntry("reserved", 0).containsEntry("available", 20);
            assertConsistent(product);
        }
    }

    /** BR-9: releases and reservations of two products, named in opposite order, run together without deadlock. */
    @Test
    void releasesAndReservationsDoNotDeadlock() throws Exception {
        UUID warehouse = warehouse("WH-A", "DE");
        UUID a = product(UUID.randomUUID(), "SERIALIZED");
        UUID b = product();
        stock(a, location(warehouse, "A-01"), 20);
        stock(a, location(warehouse, "A-02"), 20);
        stock(b, location(warehouse, "A-03"), 40);
        List<UUID> old = IntStream.range(0, 20).mapToObj(i -> UUID.randomUUID()).toList();
        old.forEach(order -> task(order, line(a, 1), line(b, 1)).run());

        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < old.size(); i++) {
            tasks.add(cancel(old.get(i)));
            tasks.add(i % 2 == 0 ? task(UUID.randomUUID(), line(a, 1), line(b, 1))
                    : task(UUID.randomUUID(), line(b, 1), line(a, 1)));
        }
        awaitAll(submitTogether(tasks));

        assertThat(old).extracting(order -> reservations(order).getFirst().get("status")).containsOnly("RELEASED");
        assertThat(total(a)).containsEntry("on_hand", 40).containsEntry("reserved", 20);
        assertThat(total(b)).containsEntry("on_hand", 40).containsEntry("reserved", 20);
        assertThat(jdbc.sql("SELECT count(*) FROM inventory_unit WHERE product_id = ? AND status = 'RESERVED'")
                .param(a).query(Integer.class).single()).isEqualTo(20);
        assertConsistent(a);
        assertConsistent(b);
    }

    private Runnable cancel(UUID order) {
        String message = envelope(UUID.randomUUID(), CANCELLED, order, cancelData(order, "READY_FOR_PICKING"));
        return () -> listener.onOrderEvent(message);
    }

    private Runnable task(UUID order, Line... lines) {
        String message = envelope(UUID.randomUUID(), CREATED, order, orderData(order, "DE", lines));
        return () -> listener.onOrderEvent(message);
    }

    private Future<?> submit(UUID order, Line... lines) {
        return threads.submit(task(order, lines));
    }

    private List<Future<?>> submitTogether(List<Runnable> tasks) {
        var start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (Runnable task : tasks) {
            futures.add(threads.submit(() -> {
                waitFor(start);
                task.run();
            }));
        }
        start.countDown();
        return futures;
    }

    private static void waitFor(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void awaitAll(List<Future<?>> futures) throws Exception {
        for (Future<?> future : futures) {
            future.get(60, TimeUnit.SECONDS);
        }
    }

    private Connection lockProductRow(UUID productId) throws SQLException {
        return lockProductRow(productId, "FOR UPDATE");
    }

    /** A transaction of its own that holds the row until it is committed or closed. */
    private Connection lockProductRow(UUID productId, String lock) throws SQLException {
        Connection connection = dataSource.getConnection();
        try {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement(
                    "SELECT 1 FROM product_stock WHERE product_id = ? " + lock)) {
                statement.setObject(1, productId);
                statement.executeQuery().close();
            }
            return connection;
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }

    /** A transaction of its own that holds the key of the order in {@code order_cancellation}. */
    private Connection insertUncommittedCancellation(UUID orderId) throws SQLException {
        Connection connection = dataSource.getConnection();
        try {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement(
                    "INSERT INTO order_cancellation (fulfillment_order_id, seller_id) VALUES (?, ?)")) {
                statement.setObject(1, orderId);
                statement.setObject(2, seller);
                statement.executeUpdate();
            }
            return connection;
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }

    /** Until this many sessions of the database wait for a lock. */
    private void awaitBlocked(int sessions) {
        await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.sql("""
                        SELECT count(*) FROM pg_stat_activity
                        WHERE datname = current_database() AND wait_event_type = 'Lock'""")
                .query(Integer.class).single() == sessions);
    }

    private static UUID idStartingWith(char first) {
        return UUID.fromString(first + "%07x-0000-7000-8000-%012x".formatted(
                ThreadLocalRandom.current().nextInt(0x1000000),
                ThreadLocalRandom.current().nextLong(0x1000000000000L)));
    }
}
