package com.wfp.inbound.shipment.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inbound.readmodel.TrackingMode;
import com.wfp.inbound.shipment.InboundLineRejection;
import com.wfp.inbound.shipment.InboundPackage;
import com.wfp.inbound.shipment.InboundShipment;
import com.wfp.inbound.shipment.InboundShipmentLine;
import com.wfp.inbound.shipment.InboundUnit;
import com.wfp.inbound.shipment.RejectionReason;
import com.wfp.inbound.shipment.ShipTo;
import com.wfp.inbound.shipment.ShipmentStatus;
import com.wfp.inbound.shipment.UnitOutcome;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The seller view of a shipment. It never contains a warehouse, a location or a staff user (ADR-0017 C). */
public record ShipmentResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String shipmentNumber,
        @Schema(requiredMode = REQUIRED) ShipmentStatus status, LocalDate expectedArrivalDate,
        @Schema(requiredMode = REQUIRED) ShipTo shipTo, @Schema(requiredMode = REQUIRED) List<Line> lines,
        @Schema(requiredMode = REQUIRED) List<Package> packages,
        @Schema(description = "Set at receipt") Integer packagesReceivedCount,
        @Schema(description = "Set at receipt: a received quantity differs from the expected one") Boolean hasDiscrepancy,
        @Schema(requiredMode = REQUIRED) Instant createdAt, Instant submittedAt, Instant receivedAt,
        Instant inspectedAt, Instant completedAt, Instant cancelledAt,
        @Schema(description = "The seller's own text") String cancelReason,
        @Schema(description = "Set when staff cancelled: NOT_ARRIVED, SELLER_REQUEST, DAMAGED_IN_TRANSIT or OTHER")
        String cancelReasonCode, @Schema(requiredMode = REQUIRED) long version) {

    @Schema(name = "ShipmentLine")
    public record Line(
            @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) int lineNo,
            @Schema(requiredMode = REQUIRED) UUID productId, @Schema(requiredMode = REQUIRED) String sku,
            @Schema(requiredMode = REQUIRED) String productName,
            @Schema(requiredMode = REQUIRED) TrackingMode trackingMode,
            @Schema(requiredMode = REQUIRED) int expectedQuantity, Integer receivedQuantity, Integer acceptedQuantity,
            Integer rejectedQuantity, @Schema(requiredMode = REQUIRED) int putAwayQuantity,
            @Schema(requiredMode = REQUIRED) List<Rejection> rejections,
            @Schema(requiredMode = REQUIRED, description = "Photos in attachment-service") List<UUID> attachmentIds,
            @Schema(requiredMode = REQUIRED, description = "Serialized products only, after inspection")
            List<Unit> units) {

        static Line from(InboundShipmentLine l) {
            return new Line(l.getId(), l.getLineNo(), l.getProductId(), l.getSku(), l.getProductName(),
                    l.getTrackingMode(), l.getExpectedQuantity(), l.getReceivedQuantity(), l.getAcceptedQuantity(),
                    l.getRejectedQuantity(), l.getPutAwayQuantity(),
                    l.getRejections().stream().map(Rejection::from).toList(), l.getAttachmentIds(),
                    l.getUnits().stream().map(Unit::from).toList());
        }
    }

    @Schema(name = "ShipmentRejection")
    public record Rejection(
            @Schema(requiredMode = REQUIRED) RejectionReason reasonCode, @Schema(requiredMode = REQUIRED) int quantity,
            String note) {

        static Rejection from(InboundLineRejection r) {
            return new Rejection(r.getReasonCode(), r.getQuantity(), r.getNote());
        }
    }

    @Schema(name = "ShipmentUnit")
    public record Unit(
            @Schema(requiredMode = REQUIRED) String barcode, String manufacturerSerial,
            @Schema(requiredMode = REQUIRED) UnitOutcome outcome, RejectionReason reasonCode) {

        static Unit from(InboundUnit u) {
            return new Unit(u.getBarcode(), u.getManufacturerSerial(), u.getOutcome(), u.getReasonCode());
        }
    }

    @Schema(name = "ShipmentPackage")
    public record Package(
            @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) int packageNo, String carrier,
            String trackingNumber,
            @Schema(requiredMode = REQUIRED, description = "NOT_ARRIVED, DAMAGED_PACKAGING") List<String> receiptFlags) {

        static Package from(InboundPackage p) {
            return new Package(p.getId(), p.getPackageNo(), p.getCarrier(), p.getTrackingNumber(), p.getReceiptFlags());
        }
    }

    public static ShipmentResponse from(InboundShipment s) {
        return new ShipmentResponse(s.getId(), s.getShipmentNumber(), s.getStatus(), s.getExpectedArrivalDate(),
                s.getShipTo(), s.getLines().stream().map(Line::from).toList(),
                s.getPackages().stream().map(Package::from).toList(), s.getPackagesReceivedCount(),
                s.getHasDiscrepancy(), s.getCreatedAt(), s.getSubmittedAt(), s.getReceivedAt(), s.getInspectedAt(),
                s.getCompletedAt(), s.getCancelledAt(), s.getCancelReason(), s.getCancelReasonCode(), s.getVersion());
    }
}
