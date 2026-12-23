package com.wfp.catalog.product.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.catalog.product.Product;
import com.wfp.catalog.product.TrackingMode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** The {@code ProductSnapshot} of events.md (no description) plus {@code updatedAt} (UC-CATALOG-006). */
public record ProductBackfillItem(
        @Schema(requiredMode = REQUIRED) UUID productId, @Schema(requiredMode = REQUIRED) UUID sellerId,
        @Schema(requiredMode = REQUIRED) String sku, @Schema(requiredMode = REQUIRED) String name, String barcode,
        @Schema(requiredMode = REQUIRED) TrackingMode trackingMode, @Schema(requiredMode = REQUIRED) boolean active,
        @Schema(requiredMode = REQUIRED) boolean trackingModeLocked, @Schema(requiredMode = REQUIRED) int weightGrams,
        @Schema(requiredMode = REQUIRED) int lengthMm, @Schema(requiredMode = REQUIRED) int widthMm,
        @Schema(requiredMode = REQUIRED) int heightMm, @Schema(requiredMode = REQUIRED) long version,
        @Schema(requiredMode = REQUIRED) Instant updatedAt) {

    public static ProductBackfillItem from(Product p) {
        return new ProductBackfillItem(p.getId(), p.getSellerId(), p.getSku(), p.getName(), p.getBarcode(),
                p.getTrackingMode(), p.isActive(), p.isTrackingModeLocked(), p.getWeightGrams(), p.getLengthMm(),
                p.getWidthMm(), p.getHeightMm(), p.getVersion(), p.getUpdatedAt());
    }
}
