package com.wfp.warehouse.location.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** Optional body of the location actions (TL-6). */
public record LocationActionRequest(
        @Schema(description = "Optional; if sent it must be the current version, otherwise 409 CONCURRENT_MODIFICATION.")
        Long version) {
}
