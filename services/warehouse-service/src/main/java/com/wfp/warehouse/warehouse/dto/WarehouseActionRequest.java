package com.wfp.warehouse.warehouse.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** Optional body of the warehouse actions (TL-6). */
public record WarehouseActionRequest(
        @Schema(description = "Optional; if sent it must be the current version, otherwise 409 CONCURRENT_MODIFICATION.")
        Long version) {
}
