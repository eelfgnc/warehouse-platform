package com.wfp.inventory.adjustment.dto;

import com.wfp.inventory.common.validation.NoNul;
import com.wfp.inventory.quarantine.RejectionReason;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * UC-INVENTORY-008. Which of {@code quantityDelta} and {@code unitBarcodes} is needed depends on the product's tracking
 * mode, so the service checks that. Barcodes are trimmed (TL-14), a blank {@code sellerNote} counts as none. The note
 * is staff-only, so {@code toString} shows neither text.
 */
@Schema(name = "CreateStockAdjustmentRequest")
public record CreateStockAdjustmentRequest(
        @NotNull UUID productId,
        @NotNull @Schema(description = "An active STORAGE location in one of the caller's warehouses") UUID locationId,
        @NotNull RequestedReason reasonCode,
        @Schema(description = "QUANTITY products only: signed, not 0, negative for LOST and DAMAGED, positive for FOUND")
        @Min(-CreateStockAdjustmentRequest.MAX_QUANTITY) @Max(CreateStockAdjustmentRequest.MAX_QUANTITY)
        Integer quantityDelta,
        @Schema(description = "SERIALIZED products only: the warehouse barcodes of the units, each once")
        @Size(max = CreateStockAdjustmentRequest.MAX_UNITS) List<@NotBlank @NoNul String> unitBarcodes,
        @Schema(description = "For staff only; never shown to sellers")
        @NotBlank @Size(max = 1000) @NoNul String note,
        @Schema(description = "The only text the seller sees: in the notification and, for DAMAGED, as the reason "
                + "note of the quarantine lot. Required for the damage reason OTHER")
        @Size(max = 500) @NoNul String sellerNote,
        @Schema(description = "DAMAGED only, and required for it") RejectionReason damageReasonCode,
        @Schema(description = "DAMAGED only: photos of the damage, each once")
        @Size(max = CreateStockAdjustmentRequest.MAX_ATTACHMENTS) List<@NotNull UUID> attachmentIds,
        @Schema(description = "DAMAGED only, and required for it: an active QUARANTINE location in the warehouse of "
                + "locationId")
        UUID quarantineLocationId) {

    /** Items of one adjustment by quantity (TL-12). */
    static final int MAX_QUANTITY = 100_000;
    /** Units of one SERIALIZED adjustment, so that its event stays below 1 MB (as ADR-0018 for shipment lines). */
    static final int MAX_UNITS = 2_000;
    /** Photos of one adjustment (TL-12). */
    static final int MAX_ATTACHMENTS = 10;

    public CreateStockAdjustmentRequest {
        // a null element stays one, for @NotBlank to report
        unitBarcodes = unitBarcodes == null ? null
                : unitBarcodes.stream().map(code -> code == null ? null : code.strip()).toList();
        sellerNote = sellerNote == null || sellerNote.isBlank() ? null : sellerNote;
        // an empty list is none, so that it is the same request for the Idempotency-Key
        attachmentIds = attachmentIds == null || attachmentIds.isEmpty() ? null : attachmentIds;
    }

    @Override
    public String toString() {
        return "CreateStockAdjustmentRequest[productId=" + productId + ", locationId=" + locationId + ", reasonCode="
                + reasonCode + "]";
    }
}
