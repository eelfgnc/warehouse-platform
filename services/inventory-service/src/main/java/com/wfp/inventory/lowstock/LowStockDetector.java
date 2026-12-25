package com.wfp.inventory.lowstock;

import com.wfp.inventory.stock.ProductStockLocked;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * UC-INVENTORY-018: before a transaction that locked products commits, compares each seller total with its threshold
 * and publishes an event if the alert state changes. The result of the whole transaction counts.
 *
 * <p>Exactly one event per crossing: every writer of a total or of a threshold holds the {@code product_stock} row of
 * the product, so they run one after the other and each sees the state the previous one committed. The threshold rows
 * are locked last (after the stock rows) and only under their product lock, so they add no way to deadlock.
 */
@Component
@RequiredArgsConstructor
class LowStockDetector {

    private final LowStockRepository repository;
    private final LowStockEvents events;
    private final Clock clock;

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    void onStockLocked(ProductStockLocked locked) {
        Map<String, String> current = MDC.getCopyOfContextMap();
        MDC.setContextMap(locked.logContext()); // the events continue the trace of what changed the stock
        try {
            evaluate(locked.productIds());
        } finally {
            if (current == null) {
                MDC.clear();
            } else {
                MDC.setContextMap(current);
            }
        }
    }

    void evaluate(List<UUID> productIds) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        for (var row : repository.lockForEvaluation(productIds)) {
            AlertState state = AlertState.of(row.available(), row.threshold());
            if (state == row.state()) {
                continue;
            }
            repository.changeState(row.productId(), state, now);
            if (state == AlertState.LOW) {
                events.detected(row.sellerId(), row.productId(), row.sku(), row.available(), row.threshold(), now);
            } else {
                events.resolved(row.sellerId(), row.productId(), row.sku(), row.available(), row.threshold(), now);
            }
        }
    }
}
