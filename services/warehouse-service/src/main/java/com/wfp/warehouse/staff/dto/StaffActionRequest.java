package com.wfp.warehouse.staff.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** Optional body of deactivate and reactivate (TL-6). */
public record StaffActionRequest(
        @Schema(description = "Optional; if sent it must be the current version, otherwise 409 CONCURRENT_MODIFICATION.")
        Long version) {
}
