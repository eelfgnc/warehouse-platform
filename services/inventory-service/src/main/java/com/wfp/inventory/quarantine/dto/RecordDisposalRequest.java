package com.wfp.inventory.quarantine.dto;

import com.wfp.inventory.common.validation.NoNul;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * UC-INVENTORY-007. A blank note counts as none, everything else is kept as sent. The note is staff-only, so
 * {@code toString} does not show it.
 */
@Schema(name = "RecordDisposalRequest")
public record RecordDisposalRequest(
        @NotNull @Schema(description = "The current version of the lot") Long version,
        @Schema(description = "For staff only, e.g. how the goods were disposed of; never shown to sellers")
        @Size(max = 500) @NoNul String note) {

    public RecordDisposalRequest {
        note = note == null || note.isBlank() ? null : note;
    }

    @Override
    public String toString() {
        return "RecordDisposalRequest[version=" + version + "]";
    }
}
