package com.wfp.inventory.move.dto;

import com.wfp.inventory.common.validation.NoNul;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * UC-INVENTORY-021. Which of {@code quantity} and {@code unitBarcodes} is needed depends on the product's tracking mode,
 * so the service checks that. Barcodes are trimmed (TL-14), a blank {@code note} counts as none. The note is
 * staff-only, so {@code toString} does not show it.
 */
@Schema(name = "CreateStockMoveRequest")
public record CreateStockMoveRequest(
        @NotNull UUID productId,
        @NotNull @Schema(description = "A location of one of the caller's warehouses; may be inactive or of any type")
        UUID fromLocationId,
        @NotNull @Schema(description = "Another, active STORAGE location of the same warehouse") UUID toLocationId,
        @Schema(description = "QUANTITY products only, and required for them: how many of the available ones move")
        @Min(1) @Max(CreateStockMoveRequest.MAX_QUANTITY) Integer quantity,
        @Schema(description = "SERIALIZED products only, and required for them: the warehouse barcodes of available "
                + "units at fromLocationId, each once")
        @Size(max = CreateStockMoveRequest.MAX_UNITS) List<@NotBlank @NoNul String> unitBarcodes,
        @Schema(description = "For staff only; never shown to sellers") @Size(max = 1000) @NoNul String note) {

    /** Items of one move by quantity (TL-12). */
    static final int MAX_QUANTITY = 100_000;
    /** Units of one SERIALIZED move (UC-INVENTORY-021). */
    static final int MAX_UNITS = 100;

    public CreateStockMoveRequest {
        // a null element stays one, for @NotBlank to report
        unitBarcodes = unitBarcodes == null ? null
                : unitBarcodes.stream().map(code -> code == null ? null : code.strip()).toList();
        note = note == null || note.isBlank() ? null : note;
    }

    @Override
    public String toString() {
        return "CreateStockMoveRequest[productId=" + productId + ", fromLocationId=" + fromLocationId
                + ", toLocationId=" + toLocationId + "]";
    }
}
