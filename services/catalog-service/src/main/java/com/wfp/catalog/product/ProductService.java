package com.wfp.catalog.product;

import com.wfp.catalog.common.audit.AuditEventPublisher;
import com.wfp.catalog.common.error.ApiException;
import com.wfp.catalog.common.error.FieldViolation;
import com.wfp.catalog.common.outbox.OutboundEvent;
import com.wfp.catalog.common.outbox.OutboxPublisher;
import com.wfp.catalog.common.security.CurrentUser;
import com.wfp.catalog.common.util.Ids;
import com.wfp.catalog.common.util.Timestamps;
import com.wfp.catalog.product.dto.CreateProductRequest;
import com.wfp.catalog.product.dto.ProductResponse;
import com.wfp.catalog.product.dto.ProductSnapshot;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService {

    public static final String TOPIC = "catalog.product.events";
    static final String SKU_UNIQUE_INDEX = "uq_product_seller_sku";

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
        if (request.sellerId() != null && !request.sellerId().equals(sellerId)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", "The request is invalid.",
                    List.of(new FieldViolation("sellerId", "SELLER_MISMATCH", "must match the authenticated seller")));
        }
        if (products.existsBySellerAndSkuIgnoreCase(sellerId, request.sku())) {
            throw duplicateSku(request.sku());
        }

        var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Product product = new Product(Ids.newId(), sellerId, request.sku(), request.name(), request.description(),
                request.weightGrams(), request.lengthMm(), request.widthMm(), request.heightMm(),
                request.trackingMode(), request.barcode(), user.userId(), now);
        try {
            products.saveAndFlush(product); // flush now: the unique index must decide before the events are written
        } catch (DataIntegrityViolationException e) {
            if (isSkuViolation(e)) {
                throw duplicateSku(request.sku());
            }
            throw e;
        }

        outbox.publish(new OutboundEvent(TOPIC, product.getId().toString(), "catalog.ProductCreated.v1",
                product.getId().toString(), sellerId, ProductSnapshot.of(product, Timestamps.format(now))));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("sku", product.getSku());
        details.put("name", product.getName());
        details.put("trackingMode", product.getTrackingMode().name());
        audit.record("PRODUCT_CREATED", "PRODUCT", product.getId(), sellerId, details);
        return ProductResponse.from(product);
    }

    /** UC-CATALOG-002: another seller's product is {@code 404}, never {@code 403}. */
    @Transactional(readOnly = true)
    public ProductResponse get(CurrentUser user, UUID productId) {
        var found = user.isSeller()
                ? products.findByIdAndSellerId(productId, user.requireSellerId())
                : products.findById(productId);
        return found.map(ProductResponse::from)
                .orElseThrow(() -> ApiException.notFound("Product " + productId + " was not found."));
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
