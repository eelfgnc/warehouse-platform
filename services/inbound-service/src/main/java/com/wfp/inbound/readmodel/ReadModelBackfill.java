package com.wfp.inbound.readmodel;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;

/**
 * UC-INBOUND-011 A3 and the decision in issue #67: on start, every empty read-model table (all of them with
 * {@code READ_MODEL_BACKFILL=force}) is filled from the owner's snapshot endpoint. It runs in the background and tries
 * again until the owner answers, so the service starts without the others.
 */
@Component
class ReadModelBackfill implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(ReadModelBackfill.class);
    /** Later passes look back a little further than the pass before, in case the clocks of the services differ. */
    private static final Duration OVERLAP = Duration.ofMinutes(5);
    private static final int MAX_PASSES = 10;

    /** {@code save} gets the snapshot and the start of the pass, and returns whether the row was written. */
    private record Source<T>(String table, String url, ParameterizedTypeReference<SnapshotClient.Page<T>> type,
                             BiPredicate<T, Instant> save) {
    }

    private final ReadModelStore store;
    private final SnapshotClient client;
    private final BackfillProperties properties;
    private final Clock clock;
    private final List<Source<?>> sources;
    private List<Source<?>> pending = List.of();
    private Thread worker;

    ReadModelBackfill(ReadModelStore store, SnapshotClient client, BackfillProperties properties, Clock clock) {
        this.store = store;
        this.client = client;
        this.properties = properties;
        this.clock = clock;
        this.sources = List.of(
                new Source<>("product_summary", properties.catalogUrl() + "/internal/v1/products",
                        new ParameterizedTypeReference<SnapshotClient.Page<ProductSnapshot>>() {
                        }, (product, readAt) -> store.save(product)),
                // the snapshot has no event time; it was the current state when it was read
                new Source<>("warehouse_summary", properties.warehouseUrl() + "/internal/v1/warehouses",
                        new ParameterizedTypeReference<SnapshotClient.Page<WarehouseSnapshot>>() {
                        }, store::save),
                new Source<>("location_summary", properties.warehouseUrl() + "/internal/v1/locations",
                        new ParameterizedTypeReference<SnapshotClient.Page<LocationSnapshot>>() {
                        }, (location, readAt) -> store.save(location)));
    }

    /** Decided before the Kafka listeners start: their first event would make an empty table look filled. */
    @Override
    public void afterSingletonsInstantiated() {
        pending = sources.stream().filter(s -> properties.force() || store.isEmpty(s.table())).toList();
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (!pending.isEmpty()) {
            worker = Thread.ofVirtual().name("read-model-backfill").start(this::run);
        }
    }

    @PreDestroy
    void stop() {
        if (worker != null) {
            worker.interrupt();
        }
    }

    void run() {
        var open = new ArrayList<>(pending);
        while (true) {
            open.removeIf(this::filled);
            if (open.isEmpty()) {
                return;
            }
            try {
                Thread.sleep(properties.retryDelay());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private boolean filled(Source<?> source) {
        try {
            log.info("Backfill of {} finished, {} rows written", source.table(), fill(source));
            return true;
        } catch (RuntimeException e) {
            String reason = e instanceof RestClientResponseException http
                    ? "HTTP status " + http.getStatusCode().value() : e.toString();
            log.warn("Backfill of {} failed, next attempt in {}: {}", source.table(), properties.retryDelay(), reason);
            return false;
        }
    }

    /**
     * A row that changes while the pages are read can move another row to a page that was already read. So the changes
     * since the start of the pass are read again until a pass brings nothing new.
     */
    private <T> int fill(Source<T> source) {
        int total = 0;
        Instant from = null;
        for (int pass = 0; pass < MAX_PASSES; pass++) {
            Instant started = clock.instant();
            int written = 0;
            int pages = 1;
            for (int page = 0; page < pages; page++) {
                var answer = client.page(source.url(), from, page, source.type());
                pages = answer.page().totalPages();
                for (T snapshot : answer.content()) {
                    written += source.save().test(snapshot, started) ? 1 : 0;
                }
            }
            total += written;
            if (written == 0) {
                break;
            }
            from = started.minus(OVERLAP);
        }
        return total;
    }
}
