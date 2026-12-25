package com.wfp.inventory.lowstock;

import com.wfp.inventory.common.audit.AuditEventPublisher;
import com.wfp.inventory.common.error.ApiException;
import com.wfp.inventory.common.error.FieldViolation;
import com.wfp.inventory.common.security.CurrentUser;
import com.wfp.inventory.common.security.SellerFilter;
import com.wfp.inventory.common.web.SortParameter;
import com.wfp.inventory.lowstock.dto.LowStockThresholdResponse;
import com.wfp.inventory.lowstock.dto.SetLowStockThresholdRequest;
import com.wfp.inventory.stock.StockRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * UC-INVENTORY-004. A change locks the product's totals row first, like every stock writer, and applies the alert rule
 * itself: a new or changed threshold that crosses the current total publishes at once (BR-4).
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class LowStockThresholdService {

    private static final Map<String, String> SORT = Map.of(
            "createdAt", "t.created_at",
            "sku", "lower(p.sku)",
            "alertState", "t.alert_state");
    private static final String AUDIT_ACTION = "LOW_STOCK_THRESHOLD_CHANGED";
    private static final String AUDIT_RESOURCE = "LOW_STOCK_THRESHOLD";

    private final LowStockRepository repository;
    private final StockRepository stock;
    private final LowStockEvents events;
    private final AuditEventPublisher audit;
    private final Clock clock;

    static String orderBy(String[] sort) {
        return SortParameter.orderBy(sort, SORT, "t.created_at DESC", "t.id");
    }

    @Transactional(readOnly = true)
    public Page<LowStockThresholdResponse> list(CurrentUser user, String sellerId, String[] sort, int page, int size) {
        return repository.search(SellerFilter.of(user, sellerId), orderBy(sort), page, size);
    }

    @Transactional
    public LowStockThresholdResponse set(CurrentUser user, UUID productId, SetLowStockThresholdRequest request) {
        UUID sellerId = user.requireSellerId();
        String sku = lockOwnProduct(sellerId, productId);
        var stored = repository.lock(productId).orElse(null);
        int threshold = request.threshold();
        if (stored != null) {
            requireVersion(stored.version(), request.version());
            if (stored.threshold() == threshold) {
                return repository.find(productId); // A6, TL-7
            }
        }
        int available = repository.available(productId);
        AlertState before = stored == null ? AlertState.OK : stored.state();
        AlertState after = AlertState.of(available, threshold);
        AlertState changed = after == before ? null : after;
        Instant now = now();
        if (stored == null) {
            repository.insert(productId, sellerId, threshold, changed, now, user.userId());
        } else {
            repository.update(productId, threshold, changed, now, user.userId());
        }
        if (changed == AlertState.LOW) {
            events.detected(sellerId, productId, sku, available, threshold, now);
        } else if (changed == AlertState.OK) {
            events.resolved(sellerId, productId, sku, available, threshold, now);
        }
        audit(sellerId, productId, sku, stored == null ? null : stored.threshold(), threshold);
        return repository.find(productId);
    }

    /** No version check (UC-INVENTORY-004 OD-2). */
    @Transactional
    public void remove(CurrentUser user, UUID productId) {
        UUID sellerId = user.requireSellerId();
        String sku = lockOwnProduct(sellerId, productId);
        var stored = repository.lock(productId)
                .orElseThrow(() -> ApiException.notFound("The product has no low-stock threshold."));
        repository.delete(productId);
        if (stored.state() == AlertState.LOW) {
            events.resolved(sellerId, productId, sku, repository.available(productId), null, now());
        }
        audit(sellerId, productId, sku, stored.threshold(), null);
    }

    /**
     * E3: an unknown product and another seller's product are the same {@code 404}, checked before anything is
     * written. A product without stock gets its totals row here, to have something to lock.
     */
    private String lockOwnProduct(UUID sellerId, UUID productId) {
        String sku = repository.skuOfOwnProduct(productId, sellerId)
                .orElseThrow(() -> ApiException.notFound("Product not found."));
        stock.lockProducts(List.of(productId), sellerId);
        return sku;
    }

    private static void requireVersion(long current, Long sent) {
        if (sent == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.",
                    List.of(new FieldViolation("version", "REQUIRED", "is required to change a threshold")));
        }
        if (sent != current) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The threshold was modified in the meantime. Reload it and try again.");
        }
    }

    private void audit(UUID sellerId, UUID productId, String sku, Integer oldThreshold, Integer newThreshold) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("sku", sku);
        if (oldThreshold != null) {
            details.put("oldThreshold", oldThreshold);
        }
        if (newThreshold != null) {
            details.put("newThreshold", newThreshold);
        }
        audit.record(AUDIT_ACTION, AUDIT_RESOURCE, productId, sellerId, details);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
