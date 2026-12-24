package com.wfp.fulfillment.readmodel;

import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;

/**
 * UC-FULFILLMENT-013 A1 and the backfill decision of issue #93: on start, an empty {@code product_summary} (or any,
 * with {@code READ_MODEL_BACKFILL=force}) is filled from catalog's snapshot endpoint. It runs in the background, next
 * to the event consumer, and tries again until catalog answers (E2), so the service starts without it.
 */
@Component
@Slf4j
class ProductBackfill implements SmartInitializingSingleton {

    private final ProductSummaryStore store;
    private final CatalogClient client;
    private final BackfillProperties properties;
    private boolean needed;
    private Thread worker;

    ProductBackfill(ProductSummaryStore store, CatalogClient client, BackfillProperties properties) {
        this.store = store;
        this.client = client;
        this.properties = properties;
    }

    /** Decided before the Kafka listeners start: their first event would make an empty table look filled. */
    @Override
    public void afterSingletonsInstantiated() {
        needed = properties.force() || store.isEmpty();
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (needed) {
            worker = Thread.ofVirtual().name("product-backfill").start(this::run);
        }
    }

    @PreDestroy
    void stop() {
        if (worker != null) {
            worker.interrupt();
        }
    }

    private void run() {
        while (!filled()) {
            try {
                Thread.sleep(properties.retryDelay());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private boolean filled() {
        try {
            log.info("Backfill of product_summary finished, {} rows written", fill());
            return true;
        } catch (RuntimeException e) {
            // never a message: it can quote a response body, for example the one with the token
            String reason = e instanceof RestClientResponseException http
                    ? "HTTP status " + http.getStatusCode().value()
                    : e.getClass().getSimpleName() + " / "
                            + NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName();
            log.warn("Backfill of product_summary failed, next attempt in {}: {}", properties.retryDelay(), reason);
            return false;
        }
    }

    /**
     * A product that changes while the pages are read moves to the end of the list, and every product after its old
     * place moves up by one. The next page would then skip one. So the reading goes on from the time of the last
     * product instead of the next page number. Changes after the end arrive as events.
     */
    private int fill() {
        Instant from = null;
        int page = 0;
        int written = 0;
        while (true) {
            var answer = client.products(from, page);
            for (ProductSnapshot product : answer.content()) {
                written += store.save(product) ? 1 : 0;
            }
            if (answer.content().isEmpty() || page + 1 >= answer.page().totalPages()) {
                return written;
            }
            Instant last = answer.content().getLast().updatedAt();
            if (Objects.equals(last, from)) {
                page++; // a whole page with the same time
            } else {
                from = last;
                page = 0;
            }
        }
    }
}
