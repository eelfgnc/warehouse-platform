package com.wfp.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wfp.inventory.stock.StockRepository;
import com.wfp.inventory.support.TestTokens;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** UC-INVENTORY-018: low stock detected by the stock transactions themselves. */
class LowStockOnStockChangeIntegrationTest extends ReservationTestBase {

    @Autowired ReservationListener listener;
    @Autowired StockRepository stockRepository;
    @Autowired TransactionTemplate transaction;
    @Autowired DataSource dataSource;
    @Autowired MockMvc mvc;

    /** Criteria 1 and 2: threshold 5, available 6, reserving 2 alerts once; a further reservation does not. */
    @Test
    void aReservationThatCrossesAlertsOnce() {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 6);
        threshold(product, 5, "OK");

        reserve(UUID.randomUUID(), line(product, 2));
        reserve(UUID.randomUUID(), line(product, 1));
        reserve(UUID.randomUUID(), line(product, 50)); // fails: nothing changes

        assertThat(types(product)).containsExactly("inventory.LowStockDetected.v1");
        JsonNode data = events(product).getFirst().path("data");
        assertThat(data.path("totalAvailable").asInt()).isEqualTo(4);
        assertThat(data.path("threshold").asInt()).isEqualTo(5);
        assertThat(data.propertyNames()).doesNotContain("warehouseId", "locationId");
        assertThat(state(product)).isEqualTo("LOW");
    }

    /** BR-1: the total of all warehouses counts, not what is left in the one that ships. */
    @Test
    void theTotalOfAllWarehousesCounts() {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 5);
        stock(product, location(warehouse("WH-B", "FR"), "B-01"), 5);
        threshold(product, 5, "OK");

        reserve(UUID.randomUUID(), line(product, 5)); // empties one warehouse, total 5
        assertThat(types(product)).isEmpty();

        reserve(UUID.randomUUID(), line(product, 1));
        assertThat(types(product)).containsExactly("inventory.LowStockDetected.v1");
    }

    /** Criterion 3: a put away resolves; so does a release. Both events continue the trace of what caused them. */
    @Test
    void aPutAwayAndAReleaseResolve() {
        UUID product = product();
        UUID warehouse = warehouse("WH-A", "DE");
        UUID location = location(warehouse, "A-01");
        stock(product, location, 6);
        threshold(product, 5, "OK");
        UUID order = UUID.randomUUID();
        reserve(order, line(product, 3));

        listener.onOrderEvent(envelope(UUID.randomUUID(), CANCELLED, order, cancelData(order, "READY_FOR_PICKING")));
        assertThat(types(product)).containsExactly("inventory.LowStockDetected.v1", "inventory.LowStockResolved.v1");

        reserve(UUID.randomUUID(), line(product, 4)); // available 2
        String trace = "4bf92f3577b34da6a3ce929d0e0e4736";
        kafka.send("inbound.inbound-shipment.events", product.toString(), """
                {"specversion":"1.0","id":"%s","source":"/inbound-service","type":"inbound.InboundPutAwayRecorded.v1",
                 "subject":"%s","time":"2026-12-24T10:00:00.000Z","datacontenttype":"application/json",
                 "sellerid":"%s","traceparent":"00-%s-00f067aa0ba902b7-01",
                 "data":{"shipmentId":"%s","shipmentNumber":"IN-00000001","sellerId":"%s","warehouseId":"%s",
                 "putAwayId":"%s","items":[{"productId":"%s","trackingMode":"QUANTITY","locationId":"%s",
                 "quantity":3,"units":[]}],"recordedByUserId":"%s","recordedAt":"2026-12-24T10:00:00.000Z"}}"""
                .formatted(UUID.randomUUID(), product, seller, trace, UUID.randomUUID(), seller, warehouse,
                        UUID.randomUUID(), product, location, UUID.randomUUID())).join();

        await().atMost(Duration.ofSeconds(30)).until(() -> types(product).size() == 4);
        JsonNode resolved = events(product).get(3);
        assertThat(resolved.path("type").asString()).isEqualTo("inventory.LowStockResolved.v1");
        assertThat(resolved.path("data").path("totalAvailable").asInt()).isEqualTo(5);
        assertThat(resolved.path("data").path("threshold").asInt()).isEqualTo(5);
        assertThat(resolved.path("traceparent").asString()).contains(trace);
    }

    /** Criterion 4: the alert, the state and the stock change are committed together or not at all. */
    @Test
    void aFailedTransactionLeavesNeitherEventNorState() {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 6);
        threshold(product, 5, "OK");
        executeAsOwner("""
                CREATE FUNCTION fail_low_stock() RETURNS trigger LANGUAGE plpgsql AS
                $$ BEGIN RAISE EXCEPTION 'injected'; END $$""");
        executeAsOwner("""
                CREATE TRIGGER fail_low_stock BEFORE INSERT ON outbox_event FOR EACH ROW
                WHEN (NEW.message_key = '%s') EXECUTE FUNCTION fail_low_stock()""".formatted(product));
        try {
            UUID order = UUID.randomUUID();
            assertThatThrownBy(() -> reserve(order, line(product, 2))).isInstanceOf(RuntimeException.class);

            assertThat(reservations(order)).isEmpty();
            assertThat(total(product)).containsEntry("reserved", 0);
            assertThat(state(product)).isEqualTo("OK");
            assertThat(events(product)).isEmpty();
        } finally {
            executeAsOwner("DROP TRIGGER fail_low_stock ON outbox_event");
            executeAsOwner("DROP FUNCTION fail_low_stock()");
        }
    }

    /** BR-3 under load: all orders wait at the product lock together, then cross one after the other. */
    @Test
    void manyOrdersAtTheSameMomentAlertOnce() throws Exception {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 10);
        threshold(product, 8, "OK");

        race(product, 6, () -> reserve(UUID.randomUUID(), line(product, 1)));

        assertThat(total(product)).containsEntry("available", 4);
        assertThat(types(product)).containsExactly("inventory.LowStockDetected.v1");
        assertThat(events(product).getFirst().path("data").path("totalAvailable").asInt()).isEqualTo(7);
    }

    /** Releases at the same moment resolve once. */
    @Test
    void manyCancellationsAtTheSameMomentResolveOnce() throws Exception {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 10);
        List<UUID> orders = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            orders.add(UUID.randomUUID());
            reserve(orders.getLast(), line(product, 1));
        }
        threshold(product, 7, "LOW");
        var next = new AtomicInteger();

        race(product, 6, () -> {
            UUID order = orders.get(next.getAndIncrement());
            listener.onOrderEvent(
                    envelope(UUID.randomUUID(), CANCELLED, order, cancelData(order, "READY_FOR_PICKING")));
        });

        assertThat(types(product)).containsExactly("inventory.LowStockResolved.v1");
    }

    /** A threshold set while an order for the same product is being reserved: one alert, whoever is first. */
    @Test
    void aThresholdSetDuringAReservationAlertsOnce() throws Exception {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 6);
        String token = "Bearer " + TestTokens.token(UUID.randomUUID().toString(), List.of("SELLER"),
                seller.toString(), null);
        var next = new AtomicInteger();

        race(product, 2, () -> {
            if (next.getAndIncrement() == 0) {
                reserve(UUID.randomUUID(), line(product, 2));
                return;
            }
            try {
                mvc.perform(put("/api/v1/low-stock-thresholds/{id}", product).header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"threshold\":5}"))
                        .andExpect(status().isOk());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });

        assertThat(types(product)).containsExactly("inventory.LowStockDetected.v1");
        assertThat(events(product).getFirst().path("data").path("totalAvailable").asInt()).isEqualTo(4);
        assertThat(state(product)).isEqualTo("LOW");
    }

    /** A new writer of stock needs nothing but the lock every writer takes: a move leaves the total alone. */
    @Test
    void anyWriterThatLocksTheProductsIsEvaluated() {
        UUID product = product();
        stock(product, location(warehouse("WH-A", "DE"), "A-01"), 6);
        threshold(product, 5, "OK");

        transaction.executeWithoutResult(tx -> {
            stockRepository.lockProducts(List.of(product), seller);
            jdbc.sql("UPDATE product_stock SET on_hand = on_hand - 2 WHERE product_id = ?").param(product).update();
        });

        assertThat(types(product)).containsExactly("inventory.LowStockDetected.v1");
    }

    /** Holds the product row until all tasks wait for it, so they really run against each other. */
    private void race(UUID product, int count, Runnable task) throws Exception {
        try (ExecutorService threads = Executors.newFixedThreadPool(count);
             var holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (var statement = holder.prepareStatement(
                    "SELECT 1 FROM product_stock WHERE product_id = ? FOR UPDATE")) {
                statement.setObject(1, product);
                statement.executeQuery();
            }
            var start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(threads.submit(() -> {
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                    task.run();
                }));
            }
            start.countDown();
            await().atMost(Duration.ofSeconds(20)).until(() -> jdbc.sql("""
                            SELECT count(*) FROM pg_stat_activity
                            WHERE datname = current_database() AND wait_event_type = 'Lock'""")
                    .query(Integer.class).single() == count);
            holder.commit();
            for (Future<?> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private void reserve(UUID order, Line... lines) {
        listener.onOrderEvent(envelope(UUID.randomUUID(), CREATED, order, orderData(order, "DE", lines)));
    }

    private void threshold(UUID product, int threshold, String state) {
        jdbc.sql("""
                        INSERT INTO low_stock_threshold (id, seller_id, product_id, threshold, alert_state)
                        VALUES (?, ?, ?, ?, ?)""")
                .params(UUID.randomUUID(), seller, product, threshold, state).update();
    }

    private String state(UUID product) {
        return jdbc.sql("SELECT alert_state FROM low_stock_threshold WHERE product_id = ?").param(product)
                .query(String.class).single();
    }

    private List<JsonNode> events(UUID product) {
        return published("inventory.stock.events", product);
    }

    private List<String> types(UUID product) {
        return events(product).stream().map(event -> event.path("type").asString()).toList();
    }
}
