package com.wfp.inventory.quarantine;

import static java.util.Objects.requireNonNull;

import com.wfp.inventory.readmodel.TrackingMode;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/**
 * The fields inventory reads from {@code inbound.InboundShipmentInspected.v1} (architecture/services/events.md). Only
 * lines with rejections matter here; a contradiction in one of them fails here, so the event is dead-lettered without
 * retries (UC-INVENTORY-012 E2, TL-9). The lengths are those of the columns.
 *
 * @param quarantineLocationId set if anything was rejected
 */
public record InspectionCompleted(UUID shipmentId, String shipmentNumber, UUID sellerId, UUID warehouseId,
                                  List<Line> lines, UUID quarantineLocationId, Instant inspectedAt) {

    public InspectionCompleted {
        requireNonNull(shipmentId, "shipmentId");
        requireText(shipmentNumber, 20, "shipmentNumber");
        requireNonNull(sellerId, "sellerId");
        requireNonNull(warehouseId, "warehouseId");
        requireNonNull(inspectedAt, "inspectedAt");
        lines = List.copyOf(requireNonNull(lines, "lines"));
        require(lines.stream().map(Line::lineId).distinct().count() == lines.size(), "a line is listed twice");
    }

    public record Line(UUID lineId, UUID productId, String sku, TrackingMode trackingMode, int rejectedQuantity,
                       List<Unit> rejectedUnits, List<Rejection> rejections, List<UUID> attachmentIds) {

        public Line {
            requireNonNull(lineId, "lineId");
            requireNonNull(productId, "productId");
            rejectedUnits = rejectedUnits == null ? List.of() : List.copyOf(rejectedUnits);
            rejections = rejections == null ? List.of() : List.copyOf(rejections);
            attachmentIds = attachmentIds == null ? List.of() : List.copyOf(attachmentIds);
            require(rejectedQuantity >= 0, "rejectedQuantity is negative");
            if (rejectedQuantity > 0) {
                requireText(sku, 64, "sku");
                requireNonNull(trackingMode, "trackingMode");
                require(rejectedUnits.size() == (trackingMode == TrackingMode.SERIALIZED ? rejectedQuantity : 0),
                        "rejected units do not match quantity and tracking mode");
                require(rejections.stream().mapToLong(Rejection::quantity).sum() == rejectedQuantity,
                        "the reasons do not add up to the rejected quantity");
                require(new HashSet<>(attachmentIds).size() == attachmentIds.size(), "a photo is listed twice");
            }
        }
    }

    public record Unit(UUID unitId, String barcode, String manufacturerSerial, RejectionReason reasonCode) {

        public Unit {
            requireNonNull(unitId, "unitId");
            requireText(barcode, 20, "barcode");
            require(manufacturerSerial == null || manufacturerSerial.length() <= 128, "manufacturerSerial");
        }
    }

    public record Rejection(RejectionReason reasonCode, int quantity, String note) {

        public Rejection {
            requireNonNull(reasonCode, "reasonCode");
            require(quantity > 0, "quantity of a reason must be positive");
            require(note == null || note.length() <= 1000, "note");
            require(reasonCode != RejectionReason.OTHER || note != null && !note.isBlank(), "OTHER needs a note");
        }
    }

    private static void requireText(String value, int max, String field) {
        require(value != null && !value.isBlank() && value.length() <= max, field);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
