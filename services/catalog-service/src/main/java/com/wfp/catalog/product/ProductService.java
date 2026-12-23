package com.wfp.catalog.product;

import com.wfp.catalog.common.audit.AuditEventPublisher;
import com.wfp.catalog.common.error.ApiException;
import com.wfp.catalog.common.error.FieldViolation;
import com.wfp.catalog.common.inbox.NonRetryableEventException;
import com.wfp.catalog.common.outbox.OutboundEvent;
import com.wfp.catalog.common.outbox.OutboxPublisher;
import com.wfp.catalog.common.security.CurrentUser;
import com.wfp.catalog.common.util.Ids;
import com.wfp.catalog.common.util.Timestamps;
import com.wfp.catalog.product.dto.CreateProductRequest;
import com.wfp.catalog.product.dto.ProductBackfillItem;
import com.wfp.catalog.product.dto.ProductResponse;
import com.wfp.catalog.product.dto.ProductSnapshot;
import com.wfp.catalog.product.dto.UpdateProductRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService {

    public static final String TOPIC = "catalog.product.events";
    static final String SKU_UNIQUE_INDEX = "uq_product_seller_sku";

    /** Instants beyond these years do not fit the database type or the ISO-8601 four-digit year. */
    private static final Instant MIN_FROM = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant MAX_FROM = Instant.parse("9999-12-31T23:59:59.999Z");

    private final ProductRepository products;
    private final ProductQueryRepository queries;
    private final OutboxPublisher outbox;
    private final AuditEventPublisher audit;
    private final Clock clock;

    public ProductService(ProductRepository products, ProductQueryRepository queries, OutboxPublisher outbox,
                          AuditEventPublisher audit, Clock clock) {
        this.products = products;
        this.queries = queries;
        this.outbox = outbox;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * UC-CATALOG-001. The product, its {@code ProductCreated} event and the audit entry are written in one
     * transaction. SKU uniqueness is decided by the database index; the pre-check only gives the common case a
     * cheap answer, and a violation caused by a race is translated to the same {@code 409 DUPLICATE_SKU}.
     */
    @Transactional
    public ProductResponse create(CurrentUser user, CreateProductRequest request) {
        if (!user.isSeller()) {
            throw new AccessDeniedException("Only sellers create products");
        }
        UUID sellerId = user.requireSellerId();
        requireSameSeller(request.sellerId(), sellerId);
        if (products.existsBySellerAndSkuIgnoreCase(sellerId, request.sku())) {
            throw duplicateSku(request.sku());
        }

        var now = now();
        Product product = new Product(Ids.newId(), sellerId, request.sku(), request.name(), request.description(),
                request.weightGrams(), request.lengthMm(), request.widthMm(), request.heightMm(),
                request.trackingMode(), request.barcode(), user.userId(), now);
        saveAndFlush(product);

        publish("catalog.ProductCreated.v1", product, ProductSnapshot.of(product, Timestamps.format(now)));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("sku", product.getSku());
        details.put("name", product.getName());
        details.put("trackingMode", product.getTrackingMode().name());
        audit.record("PRODUCT_CREATED", "PRODUCT", product.getId(), sellerId, details);
        return ProductResponse.from(product);
    }

    /**
     * UC-CATALOG-003. Replaces the editable fields of an own product, active or not. A request that changes nothing
     * writes nothing (TL-7). Concurrent changes are caught twice: by comparing the sent {@code version}, and by the
     * optimistic lock of the UPDATE if another transaction commits in between.
     */
    @Transactional
    public ProductResponse update(CurrentUser user, UUID productId, UpdateProductRequest request) {
        if (!user.isSeller()) {
            throw new AccessDeniedException("Only sellers update products");
        }
        UUID sellerId = user.requireSellerId();
        Product product = products.findByIdAndSellerId(productId, sellerId).orElseThrow(() -> notFound(productId));
        requireSameSeller(request.sellerId(), sellerId);
        requireVersion(product, request.version());
        if (product.isTrackingModeLocked() && request.trackingMode() != product.getTrackingMode()) {
            throw ApiException.unprocessable("TRACKING_MODE_LOCKED",
                    "The tracking mode cannot be changed after the product was part of a submitted inbound shipment.");
        }

        Map<String, Object> changes = changes(product, request);
        if (changes.isEmpty()) {
            return ProductResponse.from(product);
        }
        if (changes.containsKey("sku")
                && products.existsOtherBySellerAndSkuIgnoreCase(sellerId, request.sku(), productId)) {
            throw duplicateSku(request.sku());
        }

        var now = now();
        product.update(request.sku(), request.name(), request.description(), request.weightGrams(),
                request.lengthMm(), request.widthMm(), request.heightMm(), request.trackingMode(), request.barcode(),
                user.userId(), now);
        saveAndFlush(product);

        publish("catalog.ProductUpdated.v1", product,
                ProductSnapshot.of(product, List.copyOf(changes.keySet()), Timestamps.format(now)));
        audit.record("PRODUCT_UPDATED", "PRODUCT", product.getId(), sellerId, changes);
        return ProductResponse.from(product);
    }

    /** UC-CATALOG-004. {@code expectedVersion} is optional (TL-6). Existing stock and orders are not touched. */
    @Transactional
    public ProductResponse deactivate(CurrentUser user, UUID productId, Long expectedVersion) {
        return changeActive(user, productId, expectedVersion, false);
    }

    /** UC-CATALOG-004. */
    @Transactional
    public ProductResponse reactivate(CurrentUser user, UUID productId, Long expectedVersion) {
        return changeActive(user, productId, expectedVersion, true);
    }

    private ProductResponse changeActive(CurrentUser user, UUID productId, Long expectedVersion, boolean active) {
        if (!user.isSeller() && !user.isAdmin()) {
            throw new AccessDeniedException("Only sellers and admins deactivate or reactivate products");
        }
        Product product = products.findForUpdate(productId)
                .filter(p -> !user.isSeller() || p.getSellerId().equals(user.requireSellerId()))
                .orElseThrow(() -> notFound(productId));
        if (expectedVersion != null) {
            requireVersion(product, expectedVersion); // first: TL-6, a version mismatch is always this error
        }
        if (product.isActive() == active) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION",
                    "The product is already " + (active ? "active." : "inactive."));
        }

        var now = now();
        if (active) {
            product.reactivate(user.userId(), now);
        } else {
            product.deactivate(user.userId(), now);
        }
        saveAndFlush(product);

        publish(active ? "catalog.ProductReactivated.v1" : "catalog.ProductDeactivated.v1", product,
                ProductSnapshot.of(product, Timestamps.format(now)));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("sku", product.getSku());
        details.put("name", product.getName());
        audit.record(active ? "PRODUCT_REACTIVATED" : "PRODUCT_DEACTIVATED", "PRODUCT", product.getId(),
                product.getSellerId(), details);
        return ProductResponse.from(product);
    }

    /**
     * UC-CATALOG-005. Runs in the transaction of the inbox. The submitted mode is authoritative: inbound validated the
     * shipment against it, so a seller edit made in between is overwritten and audited. The rows are locked while
     * reading, so a concurrent seller update waits and then fails with {@code CONCURRENT_MODIFICATION}.
     *
     * @throws NonRetryableEventException for states that cannot happen (TL-9: dead-letter topic, nothing committed)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void lockTrackingModes(InboundShipmentSubmitted shipment) {
        Map<UUID, TrackingMode> submitted = new LinkedHashMap<>();
        for (var line : shipment.lines()) {
            TrackingMode other = submitted.putIfAbsent(line.productId(), line.trackingMode());
            if (other != null && other != line.trackingMode()) {
                throw new NonRetryableEventException("Product " + line.productId() + " has two tracking modes");
            }
        }
        List<Product> found = products.findForUpdate(shipment.sellerId(), submitted.keySet());
        if (found.size() != submitted.size()) {
            throw new NonRetryableEventException("A product of shipment " + shipment.shipmentId()
                    + " does not exist or belongs to another seller");
        }

        var now = now();
        for (Product product : found) {
            TrackingMode mode = submitted.get(product.getId());
            TrackingMode previous = product.getTrackingMode();
            if (product.isTrackingModeLocked()) {
                if (previous != mode) {
                    throw new NonRetryableEventException("Product " + product.getId() + " is locked with another mode");
                }
                continue;
            }
            product.lockTrackingMode(mode, shipment.shipmentId(), now);
            saveAndFlush(product);

            boolean restored = previous != mode;
            List<String> changed = restored
                    ? List.of("trackingMode", "trackingModeLocked") : List.of("trackingModeLocked");
            publish("catalog.ProductUpdated.v1", product, ProductSnapshot.of(product, changed, Timestamps.format(now)));
            if (restored) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("previousTrackingMode", previous.name());
                details.put("restoredTrackingMode", mode.name());
                details.put("shipmentId", shipment.shipmentId().toString());
                audit.recordAsSystem("TRACKING_MODE_RESTORED", "PRODUCT", product.getId(), product.getSellerId(),
                        details);
            }
        }
    }

    /** UC-CATALOG-002: another seller's product is {@code 404}, never {@code 403}. */
    @Transactional(readOnly = true)
    public ProductResponse get(CurrentUser user, UUID productId) {
        return ProductResponse.from(find(user, productId));
    }

    private Product find(CurrentUser user, UUID productId) {
        var found = user.isSeller()
                ? products.findByIdAndSellerId(productId, user.requireSellerId())
                : products.findById(productId);
        return found.orElseThrow(() -> notFound(productId));
    }

    /**
     * UC-CATALOG-002. Tenancy is decided here: a seller always gets the token's seller and the {@code sellerId}
     * parameter is ignored (even a malformed one); staff may filter by it (an invalid UUID is {@code 400}).
     */
    @Transactional(readOnly = true)
    public Page<ProductResponse> list(CurrentUser user, String sellerIdParam, String q, String sku, Boolean active,
                                      List<TrackingMode> trackingModes, ProductSort sort, int page, int size) {
        UUID sellerId;
        if (user.isSeller()) {
            sellerId = user.requireSellerId();
        } else if (sellerIdParam == null || sellerIdParam.isBlank()) {
            sellerId = null;
        } else {
            try {
                sellerId = UUID.fromString(sellerIdParam.trim());
            } catch (IllegalArgumentException e) {
                throw ApiException.invalidParameter("sellerId", "INVALID_FORMAT", "must be a UUID");
            }
        }
        var filter = new ProductFilter(sellerId, blankToNull(q), blankToNull(sku), active, trackingModes);
        return queries.search(filter, sort, page, size).map(ProductResponse::from);
    }

    /** UC-CATALOG-006: snapshots of all sellers' products for other services, ordered by {@code updatedAt, id}. */
    @Transactional(readOnly = true)
    public Page<ProductBackfillItem> snapshots(Instant updatedFrom, int page, int size) {
        if (updatedFrom != null && (updatedFrom.isBefore(MIN_FROM) || updatedFrom.isAfter(MAX_FROM))) {
            throw ApiException.invalidParameter("updatedFrom", "OUT_OF_RANGE", "must be in the years 1 to 9999");
        }
        var request = PageRequest.of(page, size, Sort.by("updatedAt", "id"));
        var found = updatedFrom == null
                ? products.findAll(request) : products.findByUpdatedAtGreaterThanEqual(updatedFrom, request);
        return found.map(ProductBackfillItem::from);
    }

    /** Changed fields in contract order, each with its old and new value for the audit entry. A side
     * that is null (field not set) is left out of the JSON, as everywhere in our payloads. */
    private static Map<String, Object> changes(Product p, UpdateProductRequest r) {
        Map<String, Object> changes = new LinkedHashMap<>();
        addChange(changes, "sku", p.getSku(), r.sku());
        addChange(changes, "name", p.getName(), r.name());
        addChange(changes, "description", p.getDescription(), r.description());
        addChange(changes, "weightGrams", p.getWeightGrams(), r.weightGrams());
        addChange(changes, "lengthMm", p.getLengthMm(), r.lengthMm());
        addChange(changes, "widthMm", p.getWidthMm(), r.widthMm());
        addChange(changes, "heightMm", p.getHeightMm(), r.heightMm());
        addChange(changes, "trackingMode", p.getTrackingMode(), r.trackingMode());
        addChange(changes, "barcode", p.getBarcode(), r.barcode());
        return changes;
    }

    private static void addChange(Map<String, Object> changes, String field, Object oldValue, Object newValue) {
        if (!Objects.equals(oldValue, newValue)) {
            Map<String, Object> values = new LinkedHashMap<>();
            values.put("old", oldValue);
            values.put("new", newValue);
            changes.put(field, values);
        }
    }

    /** Flushes now: the unique index and the optimistic lock must decide before the events are written. */
    private void saveAndFlush(Product product) {
        String sku = product.getSku();
        try {
            products.saveAndFlush(product);
        } catch (DataIntegrityViolationException e) {
            if (isSkuViolation(e)) {
                throw duplicateSku(sku);
            }
            throw e;
        }
    }

    private void publish(String eventType, Product product, ProductSnapshot data) {
        String id = product.getId().toString();
        outbox.publish(new OutboundEvent(TOPIC, id, eventType, id, product.getSellerId(), data));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static void requireSameSeller(UUID requested, UUID sellerId) {
        if (requested != null && !requested.equals(sellerId)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.",
                    List.of(new FieldViolation("sellerId", "SELLER_MISMATCH", "must match the authenticated seller")));
        }
    }

    private static void requireVersion(Product product, long expected) {
        if (product.getVersion() != expected) {
            throw ApiException.conflict("CONCURRENT_MODIFICATION",
                    "The product was changed in the meantime. Reload it and try again.");
        }
    }

    private static ApiException notFound(UUID productId) {
        return ApiException.notFound("Product " + productId + " was not found.");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static ApiException duplicateSku(String sku) {
        return ApiException.conflict("DUPLICATE_SKU", "A product with SKU " + sku + " already exists.");
    }

    private static boolean isSkuViolation(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ConstraintViolationException cve && SKU_UNIQUE_INDEX.equals(cve.getConstraintName())) {
                return true;
            }
        }
        return false;
    }
}
