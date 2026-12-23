package com.wfp.catalog.product.dto;

import com.wfp.catalog.product.Product;
import com.wfp.catalog.product.TrackingMode;
import java.util.List;
import java.util.UUID;

/**
 * Payload of the {@code catalog.Product*.v1} events (architecture/services/events.md; no description, TL-8).
 * {@code changedFields} is only present in {@code ProductUpdated}.
 */
public record ProductSnapshot(
        UUID productId, UUID sellerId, String sku, String name, String barcode, TrackingMode trackingMode,
        boolean active, boolean trackingModeLocked, int weightGrams, int lengthMm, int widthMm, int heightMm,
        long version, List<String> changedFields, String occurredAt) {

    public static ProductSnapshot of(Product p, String occurredAt) {
        return of(p, null, occurredAt);
    }

    public static ProductSnapshot of(Product p, List<String> changedFields, String occurredAt) {
        return new ProductSnapshot(p.getId(), p.getSellerId(), p.getSku(), p.getName(), p.getBarcode(),
                p.getTrackingMode(), p.isActive(), p.isTrackingModeLocked(), p.getWeightGrams(), p.getLengthMm(),
                p.getWidthMm(), p.getHeightMm(), p.getVersion(), changedFields,
                occurredAt);
    }
}
