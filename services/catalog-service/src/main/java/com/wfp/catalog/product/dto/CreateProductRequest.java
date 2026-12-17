package com.wfp.catalog.product.dto;

import com.wfp.catalog.common.validation.NoNul;
import com.wfp.catalog.product.Gtin;
import com.wfp.catalog.product.TrackingMode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** UC-CATALOG-001. {@code sku} and {@code name} are trimmed before validation. */
public record CreateProductRequest(
        @NotBlank @Size(max = 64) @NoNul String sku,
        @NotBlank @Size(max = 200) @NoNul String name,
        @Size(max = 4000) @NoNul String description,
        @NotNull @Min(1) Integer weightGrams,
        @NotNull @Min(1) Integer lengthMm,
        @NotNull @Min(1) Integer widthMm,
        @NotNull @Min(1) Integer heightMm,
        @NotNull TrackingMode trackingMode,
        @Gtin String barcode,
        @Schema(description = "Optional; must equal the seller of the token, otherwise 422 (api-conventions section 10).")
        UUID sellerId) {

    public CreateProductRequest {
        sku = sku == null ? null : sku.strip();
        name = name == null ? null : name.strip();
    }
}
