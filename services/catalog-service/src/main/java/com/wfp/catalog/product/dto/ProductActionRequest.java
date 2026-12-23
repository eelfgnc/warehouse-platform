package com.wfp.catalog.product.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** Optional body of the deactivate and reactivate actions (UC-CATALOG-004 BR-5, TL-6). */
public record ProductActionRequest(
        @Schema(description = "Optional; if sent it must be the current version, otherwise 409 CONCURRENT_MODIFICATION.")
        Long version) {
}
