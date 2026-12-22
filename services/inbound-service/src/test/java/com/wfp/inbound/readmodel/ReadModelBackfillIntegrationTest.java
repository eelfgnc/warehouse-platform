package com.wfp.inbound.readmodel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.wfp.inbound.support.IntegrationTestBase;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

/** UC-INBOUND-011 A3 and the backfill decision of issue #67. One stub plays Keycloak and both owners. */
class ReadModelBackfillIntegrationTest extends IntegrationTestBase {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final String PRODUCTS = "/internal/v1/products";
    private static final String WAREHOUSES = "/internal/v1/warehouses";
    private static final String LOCATIONS = "/internal/v1/locations";
    private static final String NO_ROWS = "{\"content\":[],\"page\":{\"size\":100,\"number\":0,\"totalElements\":0,\"totalPages\":0}}";

    @Autowired JdbcClient jdbc;
    @Autowired ReadModelStore store;
    @Autowired RestClient.Builder http;

    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final List<String> products = new ArrayList<>();
    private volatile boolean catalogDown;
    private HttpServer stub;
    private ReadModelBackfill backfill;

    @BeforeEach
    void start() throws IOException {
        for (String table : List.of("product_summary", "warehouse_summary", "location_summary")) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        stub = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        stub.createContext("/", this::answer);
        stub.start();
    }

    @AfterEach
    void stop() {
        if (backfill != null) {
            backfill.stop();
        }
        stub.stop(0);
    }

    @Test
    void emptyTablesAreFilledFromAllPages() {
        products.add(product("SKU-1", 1));
        products.add(product("SKU-2", 7));

        startBackfill("");
        await().atMost(Duration.ofSeconds(10)).until(() -> count("location_summary") == 1);

        assertThat(jdbc.sql("SELECT sku FROM product_summary ORDER BY sku").query(String.class).list())
                .containsExactly("SKU-1", "SKU-2");
        assertThat(jdbc.sql("SELECT source_occurred_at FROM warehouse_summary").query(java.sql.Timestamp.class).single()
                .toInstant()).isEqualTo(NOW);
        assertThat(calls).contains("POST /token grant_type=client_credentials&client_id=inbound-service&client_secret=s",
                "GET " + PRODUCTS + "?page=0&size=100 Bearer t1", "GET " + PRODUCTS + "?page=1&size=100 Bearer t1",
                // read again from the start of the first pass, because rows can move between pages
                "GET " + PRODUCTS + "?page=0&size=100&updatedFrom=2026-12-01T09:55:00Z Bearer t1");
    }

    @Test
    void aFilledTableIsNotTouchedUnlessForced() {
        UUID known = UUID.randomUUID();
        store.save(new ProductSnapshot(known, known, "OLD", "Old", TrackingMode.QUANTITY, false, true, 3));
        products.add(product("SKU-1", 1));
        products.add(product("STALE", 2, known));

        startBackfill("");
        await().atMost(Duration.ofSeconds(10)).until(() -> count("location_summary") == 1);
        assertThat(calls).noneMatch(call -> call.contains(PRODUCTS));
        assertThat(count("product_summary")).isEqualTo(1);

        startBackfill("force");
        await().atMost(Duration.ofSeconds(10)).until(() -> count("product_summary") == 2);
        // the newer version wins here too
        assertThat(jdbc.sql("SELECT sku FROM product_summary WHERE product_id = ?").param(known).query(String.class)
                .single()).isEqualTo("OLD");
    }

    @Test
    void anOwnerThatIsDownIsAskedAgainAndDoesNotStopTheOthers() {
        catalogDown = true;
        products.add(product("SKU-1", 1));

        startBackfill("");
        await().atMost(Duration.ofSeconds(10)).until(() -> count("location_summary") == 1);
        assertThat(count("product_summary")).isZero();
        // an event that arrives in the meantime does not make the table count as filled
        UUID fromEvent = UUID.randomUUID();
        store.save(new ProductSnapshot(fromEvent, fromEvent, "EVENT", "New", TrackingMode.QUANTITY, false, true, 1));

        catalogDown = false;
        await().atMost(Duration.ofSeconds(10)).until(() -> count("product_summary") == 2);
        assertThat(calls.stream().filter(call -> call.contains(LOCATIONS + "?page=0&size=100 "))).hasSize(1);
    }

    private void startBackfill(String mode) {
        String url = "http://localhost:" + stub.getAddress().getPort();
        var properties = new BackfillProperties(mode, url, url, url + "/token", "inbound-service", "s",
                Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofMillis(100));
        backfill = new ReadModelBackfill(store, new SnapshotClient(http, properties), properties,
                Clock.fixed(NOW, java.time.ZoneOffset.UTC));
        backfill.afterSingletonsInstantiated();
        backfill.start();
    }

    private void answer(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getQuery();
        String body;
        int status = 200;
        if (path.equals("/token")) {
            calls.add("POST /token " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            body = "{\"access_token\":\"t1\",\"expires_in\":300}";
        } else {
            calls.add("GET " + path + "?" + query + " " + exchange.getRequestHeaders().getFirst("Authorization"));
            body = switch (path) {
                // one product per page
                case PRODUCTS -> products.isEmpty() ? NO_ROWS
                        : page(products.get(query.startsWith("page=0") ? 0 : 1), products.size());
                case WAREHOUSES -> page("""
                        {"warehouseId":"0198c3a0-0000-7000-8000-0000000000b1","code":"WH1","name":"Main",
                         "address":{"line1":"Street 1","city":"Izmir","country":"TR"},"timeZone":"Europe/Istanbul",
                         "defaultForInbound":true,"active":true,"version":1}""", 1);
                default -> page("""
                        {"locationId":"0198c3a0-0000-7000-8000-0000000000c1","code":"A-01","type":"STORAGE",
                         "warehouseId":"0198c3a0-0000-7000-8000-0000000000b1","active":true,"version":1}""", 1);
            };
            status = catalogDown && path.equals(PRODUCTS) ? 503 : 200;
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String page(String item, int totalPages) {
        return "{\"content\":[%s],\"page\":{\"size\":100,\"number\":0,\"totalElements\":%d,\"totalPages\":%d}}"
                .formatted(item, totalPages, totalPages);
    }

    private static String product(String sku, int version) {
        return product(sku, version, UUID.randomUUID());
    }

    private static String product(String sku, int version, UUID id) {
        return """
                {"productId":"%s","sellerId":"%s","sku":"%s","name":"Mug","trackingMode":"QUANTITY","active":true,
                 "trackingModeLocked":false,"weightGrams":1,"lengthMm":1,"widthMm":1,"heightMm":1,"version":%d,
                 "updatedAt":"2026-12-01T09:00:00.000Z"}""".formatted(id, id, sku, version);
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }
}
