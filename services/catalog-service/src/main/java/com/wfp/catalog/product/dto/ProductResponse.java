package com.wfp.catalog.product.dto;

import com.wfp.catalog.product.Product;
import com.wfp.catalog.product.TrackingMode;
import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** One schema for sellers and staff; it contains no warehouse data (UC-CATALOG-002 BR-3). */
public record ProductResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) UUID sellerId,
        @Schema(requiredMode = REQUIRED) String sku, @Schema(requiredMode = REQUIRED) String name, String description,
        @Schema(requiredMode = REQUIRED) int weightGrams, @Schema(requiredMode = REQUIRED) int lengthMm,
        @Schema(requiredMode = REQUIRED) int widthMm, @Schema(requiredMode = REQUIRED) int heightMm,
        @Schema(requiredMode = REQUIRED) TrackingMode trackingMode,
        @Schema(requiredMode = REQUIRED) boolean trackingModeLocked, String barcode,
        @Schema(requiredMode = REQUIRED) boolean active,
        @Schema(requiredMode = REQUIRED) Instant createdAt, @Schema(requiredMode = REQUIRED) Instant updatedAt,
        @Schema(requiredMode = REQUIRED) long version) {

    public static ProductResponse from(Product p) {
        return new ProductResponse(p.getId(), p.getSellerId(), p.getSku(), p.getName(), p.getDescription(),
                p.getWeightGrams(), p.getLengthMm(), p.getWidthMm(), p.getHeightMm(), p.getTrackingMode(),
                p.isTrackingModeLocked(), p.getBarcode(), p.isActive(), p.getCreatedAt(), p.getUpdatedAt(),
                p.getVersion());
    }
}
