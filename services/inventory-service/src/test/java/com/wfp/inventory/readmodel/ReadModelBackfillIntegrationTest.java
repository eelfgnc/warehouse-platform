package com.wfp.inventory.readmodel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.wfp.inventory.support.IntegrationTestBase;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

/** UC-INVENTORY-019 A2 and the backfill decision of issue #76. One stub plays Keycloak and both owners. */
@ExtendWith(OutputCaptureExtension.class)
class ReadModelBackfillIntegrationTest extends IntegrationTestBase {

    private static final String PRODUCTS = "/internal/v1/products";
    private static final String WAREHOUSES = "/internal/v1/warehouses";
    private static final String LOCATIONS = "/internal/v1/locations";
    private static final String SECRET = "very-secret-value";
    private static final String TOKEN = "very-secret-token";
    private static final String BASIC = "Basic " + Base64.getEncoder()
            .encodeToString(("inventory-service:" + SECRET).getBytes(StandardCharsets.UTF_8));
    private static final String NO_ROWS = "{\"content\":[],\"page\":{\"size\":100,\"number\":0,\"totalElements\":0,\"totalPages\":0}}";

    @Autowired JdbcClient jdbc;
    @Autowired ReadModelStore store;
    @Autowired RestClient.Builder http;

    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final List<Product> products = new CopyOnWriteArrayList<>();
    /** Runs after a page of products was answered. */
    private volatile Runnable afterPage = () -> { };
    private volatile boolean catalogDown;
    private HttpServer stub;
    private ConfigurableApplicationContext application;

    private record Product(UUID id, String sku, int version, Instant updatedAt) {
    }

    @BeforeEach
    void start() throws IOException {
        // other test classes leave stock behind, which refers to product_stock; the ledger is append-only for the app
        executeAsOwner("TRUNCATE reservation_attempt, reservation_allocation_unit, reservation_allocation, "
                + "reservation_line, reservation, stock_movement, inventory_unit_history, inventory_unit, stock_item CASCADE");
        for (String table : List.of("product_summary", "warehouse_summary", "location_summary", "product_stock")) {
            jdbc.sql("DELETE FROM " + table).update();
        }
        stub = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        stub.createContext("/", this::answer);
        stub.start();
    }

    @AfterEach
    void stop() {
        if (application != null) {
            application.close();
        }
        stub.stop(0);
    }

    @Test
    void emptyTablesAreFilledFromAllPagesOnStart() {
        addProduct("SKU-1", 1, 10);
        addProduct("SKU-2", 7, 20);
        // changed in the same millisecond: more of them than fit on one page
        addProduct("SKU-3", 1, 20);
        addProduct("SKU-4", 1, 20);

        startApplication("");
        awaitLocations();

        assertThat(skus()).containsExactly("SKU-1", "SKU-2", "SKU-3", "SKU-4");
        assertThat(jdbc.sql("SELECT country FROM warehouse_summary").query(String.class).single()).isEqualTo("TR");
        // UC-INVENTORY-019 criterion 3: backfilled products have their zero totals row too
        assertThat(jdbc.sql("SELECT count(*) FROM product_stock WHERE on_hand = 0 AND available = 0")
                .query(Long.class).single()).isEqualTo(4);
        assertThat(calls).contains("POST /token " + BASIC + " grant_type=client_credentials",
                "GET " + PRODUCTS + "?page=0&size=100 Bearer " + TOKEN,
                "GET " + PRODUCTS + "?page=0&size=100&updatedFrom=2026-12-01T09:00:20Z Bearer " + TOKEN,
                "GET " + PRODUCTS + "?page=1&size=100&updatedFrom=2026-12-01T09:00:20Z Bearer " + TOKEN);
    }

    @Test
    void aProductThatMovesToTheEndDoesNotHideAnother() {
        for (int i = 1; i <= 6; i++) {
            addProduct("SKU-" + i, 1, i);
        }
        afterPage = () -> {
            afterPage = () -> { };
            Product first = products.removeFirst();
            products.add(new Product(first.id(), "SKU-1", 2, Instant.parse("2026-12-01T10:00:00Z")));
        };

        startApplication("");
        awaitLocations();

        assertThat(skus()).containsExactly("SKU-1", "SKU-2", "SKU-3", "SKU-4", "SKU-5", "SKU-6");
        assertThat(jdbc.sql("SELECT source_version FROM product_summary WHERE sku = 'SKU-1'").query(Integer.class)
                .single()).isEqualTo(2);
    }

    @Test
    void aFilledTableIsNotTouchedUnlessForced() {
        UUID known = UUID.randomUUID();
        store.save(snapshot(known, "NEWER", 3));
        products.add(new Product(known, "STALE", 2, Instant.parse("2026-12-01T09:00:05Z")));
        addProduct("SKU-1", 1, 10);

        startApplication("");
        awaitLocations();
        assertThat(calls).noneMatch(call -> call.contains(PRODUCTS));
        assertThat(skus()).containsExactly("NEWER");

        application.close();
        startApplication("force");
        await().atMost(Duration.ofSeconds(10)).until(() -> count("product_summary") == 2);
        // UC-INVENTORY-019 A2: the same version rule as for events
        assertThat(skus()).containsExactly("NEWER", "SKU-1");
    }

    /** Events are consumed while the backfill runs: the newer version wins, whichever comes first. */
    @Test
    void anOwnerThatIsDownIsAskedAgainAndDoesNotStopTheOthers() {
        catalogDown = true;
        addProduct("SKU-1", 1, 10);
        UUID id = products.getFirst().id();

        startApplication("");
        awaitLocations();
        assertThat(count("product_summary")).isZero();
        // an event that arrives in the meantime does not make the table count as filled
        store.save(snapshot(id, "FROM-EVENT", 2));
        addProduct("SKU-2", 1, 20);

        catalogDown = false;
        await().atMost(Duration.ofSeconds(10)).until(() -> count("product_summary") == 2);
        assertThat(skus()).containsExactly("FROM-EVENT", "SKU-2");
        // the totals row is made although the snapshot itself was too old
        await().atMost(Duration.ofSeconds(10)).until(() -> count("product_stock") == 2);
        assertThat(calls.stream().filter(call -> call.contains(LOCATIONS + "?"))).hasSize(1);
    }

    @Test
    void secretAndTokenStayOutOfTheLogsAlsoAtDebug(CapturedOutput output) {
        var logging = LoggingSystem.get(getClass().getClassLoader());
        catalogDown = true;
        addProduct("SKU-1", 1, 10);
        try {
            startApplication("", context -> {
                logging.setLogLevel("org.springframework.web", LogLevel.DEBUG);
                logging.setLogLevel("org.springframework.http", LogLevel.DEBUG);
            });
            awaitLocations();
            await().atMost(Duration.ofSeconds(10)).until(() -> output.getAll().contains("HTTP status 503"));
        } finally {
            logging.setLogLevel("org.springframework.web", null);
            logging.setLogLevel("org.springframework.http", null);
        }

        assertThat(output.getAll()).contains("grant_type") // the request body was logged
                .doesNotContain(SECRET).doesNotContain(TOKEN).doesNotContain(BASIC.substring("Basic ".length()));
    }

    private static ProductSnapshot snapshot(UUID id, String sku, long version) {
        return new ProductSnapshot(id, id, sku, "Mug", TrackingMode.QUANTITY, true, false, version, null);
    }

    private void startApplication(String mode, ApplicationContextInitializer<?>... more) {
        String url = "http://localhost:" + stub.getAddress().getPort();
        var properties = new BackfillProperties(mode, url, url, url + "/token", "inventory-service", SECRET,
                Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofMillis(100));
        // a small application of its own, so the real start-up callbacks drive the backfill
        ApplicationContextInitializer<GenericApplicationContext> beans = context -> {
            context.registerBean(ReadModelBackfill.class, () ->
                    new ReadModelBackfill(store, new SnapshotClient(http, properties), properties));
        };
        application = new SpringApplicationBuilder(Object.class).web(WebApplicationType.NONE)
                .initializers(beans).initializers(more).run();
    }

    private void awaitLocations() {
        await().atMost(Duration.ofSeconds(10)).until(() -> count("location_summary") == 1);
    }

    private List<String> skus() {
        return jdbc.sql("SELECT sku FROM product_summary ORDER BY sku").query(String.class).list();
    }

    private void answer(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getQuery();
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");
        String body;
        int status = 200;
        if (path.equals("/token")) {
            calls.add("POST /token " + authorization + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            body = "{\"access_token\":\"" + TOKEN + "\",\"expires_in\":300}";
        } else {
            calls.add("GET " + path + "?" + query + " " + authorization);
            body = switch (path) {
                case PRODUCTS -> productPage(query);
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
        if (path.equals(PRODUCTS)) {
            afterPage.run();
        }
    }

    /** Like catalog-service: from {@code updatedFrom} on, sorted by time and ID, two products per page. */
    private String productPage(String query) {
        int page = Integer.parseInt(query.replaceAll("^page=(\\d+).*", "$1"));
        Instant from = query.contains("updatedFrom=")
                ? Instant.parse(query.replaceAll(".*updatedFrom=", "")) : Instant.MIN;
        List<Product> matching = products.stream().filter(p -> !p.updatedAt().isBefore(from))
                .sorted(Comparator.comparing(Product::updatedAt).thenComparing(p -> p.id().toString())).toList();
        if (matching.isEmpty()) {
            return NO_ROWS;
        }
        String items = matching.stream().skip(page * 2L).limit(2).map(ReadModelBackfillIntegrationTest::json)
                .collect(Collectors.joining(","));
        return page(items, (matching.size() + 1) / 2);
    }

    private static String page(String item, int totalPages) {
        return "{\"content\":[%s],\"page\":{\"size\":100,\"number\":0,\"totalElements\":%d,\"totalPages\":%d}}"
                .formatted(item, totalPages, totalPages);
    }

    private void addProduct(String sku, int version, int second) {
        products.add(new Product(UUID.randomUUID(), sku, version,
                Instant.parse("2026-12-01T09:00:00Z").plusSeconds(second)));
    }

    private static String json(Product p) {
        return """
                {"productId":"%s","sellerId":"%s","sku":"%s","name":"Mug","trackingMode":"QUANTITY","active":true,
                 "trackingModeLocked":false,"weightGrams":1,"lengthMm":1,"widthMm":1,"heightMm":1,"version":%d,
                 "updatedAt":"%s"}""".formatted(p.id(), p.id(), p.sku(), p.version(), p.updatedAt());
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }
}
