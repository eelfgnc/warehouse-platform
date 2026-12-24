package com.wfp.inbound.shipment.dto;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inbound.readmodel.ReadModels;
import com.wfp.inbound.readmodel.TrackingMode;
import com.wfp.inbound.shipment.InboundPutAwayItem;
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
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** The staff view of a shipment (UC-INBOUND-007): the seller view plus warehouse, location and staff data. */
public record StaffShipmentResponse(
        @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String shipmentNumber,
        @Schema(requiredMode = REQUIRED) UUID sellerId, @Schema(requiredMode = REQUIRED) UUID warehouseId,
        String warehouseCode, String warehouseName, UUID quarantineLocationId,
        @Schema(description = "The current code of the location") String quarantineLocationCode,
        @Schema(requiredMode = REQUIRED) ShipmentStatus status, LocalDate expectedArrivalDate,
        @Schema(requiredMode = REQUIRED) ShipTo shipTo, @Schema(requiredMode = REQUIRED) List<Line> lines,
        @Schema(requiredMode = REQUIRED) List<ShipmentResponse.Package> packages,
        @Schema(requiredMode = REQUIRED, description = "Put-away history, oldest first") List<PutAway> putAways,
        @Schema(description = "Set at receipt") Integer packagesReceivedCount,
        @Schema(description = "Set at receipt: a received quantity differs from the expected one") Boolean hasDiscrepancy,
        @Schema(requiredMode = REQUIRED) Instant createdAt, Instant submittedAt, Instant receivedAt,
        UUID receivedByUserId, Instant inspectedAt, UUID inspectedByUserId, Instant completedAt, UUID completedByUserId,
        Instant cancelledAt, UUID cancelledByUserId, ShipmentStatus cancelledFromStatus,
        @Schema(description = "The seller's own text") String cancelReason,
        @Schema(description = "Set when staff cancelled: NOT_ARRIVED, SELLER_REQUEST, DAMAGED_IN_TRANSIT or OTHER")
        String cancelReasonCode,
        @Schema(description = "Staff only") String cancelNote, @Schema(requiredMode = REQUIRED) long version) {

    @Schema(name = "StaffShipmentLine")
    public record Line(
            @Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) int lineNo,
            @Schema(requiredMode = REQUIRED) UUID productId, @Schema(requiredMode = REQUIRED) String sku,
            @Schema(requiredMode = REQUIRED) String productName,
            @Schema(requiredMode = REQUIRED) TrackingMode trackingMode,
            @Schema(requiredMode = REQUIRED) int expectedQuantity, Integer receivedQuantity, Integer acceptedQuantity,
            Integer rejectedQuantity, @Schema(requiredMode = REQUIRED) int putAwayQuantity,
            @Schema(description = "Accepted but not yet put away; set at inspection") Integer remainingPutAwayQuantity,
            @Schema(requiredMode = REQUIRED) List<ShipmentResponse.Rejection> rejections,
            @Schema(requiredMode = REQUIRED, description = "Photos in attachment-service") List<UUID> attachmentIds,
            @Schema(requiredMode = REQUIRED, description = "Serialized products only, after inspection; in the order "
                    + "of the inspection request") List<Unit> units) {

        static Line from(InboundShipmentLine l, Map<UUID, UUID> placedIn, Map<UUID, String> locationCodes) {
            Integer accepted = l.getAcceptedQuantity();
            return new Line(l.getId(), l.getLineNo(), l.getProductId(), l.getSku(), l.getProductName(),
                    l.getTrackingMode(), l.getExpectedQuantity(), l.getReceivedQuantity(), accepted,
                    l.getRejectedQuantity(), l.getPutAwayQuantity(),
                    accepted == null ? null : accepted - l.getPutAwayQuantity(),
                    l.getRejections().stream().map(ShipmentResponse.Rejection::from).toList(), l.getAttachmentIds(),
                    l.getUnits().stream().map(u -> Unit.from(u,
                            u.getPutAwayItemId() == null ? null : placedIn.get(u.getPutAwayItemId()),
                            locationCodes)).toList());
        }
    }

    @Schema(name = "StaffShipmentUnit")
    public record Unit(
            @Schema(requiredMode = REQUIRED, description = "0-based position in the line") int index,
            @Schema(requiredMode = REQUIRED) UUID unitId, @Schema(requiredMode = REQUIRED) String barcode,
            String manufacturerSerial, @Schema(requiredMode = REQUIRED) UnitOutcome outcome,
            RejectionReason reasonCode, @Schema(requiredMode = REQUIRED, description = "Put away") boolean placed,
            @Schema(description = "Where it was put away; later stock movements are not shown here") UUID locationId,
            @Schema(description = "The current code of that location") String locationCode) {

        static Unit from(InboundUnit u, UUID locationId, Map<UUID, String> locationCodes) {
            return new Unit(u.getUnitIndex(), u.getId(), u.getBarcode(), u.getManufacturerSerial(), u.getOutcome(),
                    u.getReasonCode(), u.getPutAwayItemId() != null, locationId,
                    locationId == null ? null : locationCodes.get(locationId));
        }
    }

    @Schema(name = "StaffShipmentPutAway")
    public record PutAway(
            @Schema(requiredMode = REQUIRED) UUID putAwayId, @Schema(requiredMode = REQUIRED) UUID recordedByUserId,
            @Schema(requiredMode = REQUIRED) Instant recordedAt,
            @Schema(requiredMode = REQUIRED) List<PutAwayItem> items) {
    }

    @Schema(name = "StaffShipmentPutAwayItem")
    public record PutAwayItem(
            @Schema(requiredMode = REQUIRED) UUID lineId, @Schema(requiredMode = REQUIRED) UUID locationId,
            @Schema(description = "The current code of the location") String locationCode,
            @Schema(requiredMode = REQUIRED) int quantity,
            @Schema(requiredMode = REQUIRED, description = "Serialized products only") List<String> unitBarcodes) {
    }

    /**
     * @param warehouse     from the read model; null if unknown there
     * @param locationCodes of the quarantine and put-away locations that the read model knows
     */
    public static StaffShipmentResponse from(InboundShipment s, ReadModels.WarehouseLabel warehouse,
                                             Map<UUID, String> locationCodes) {
        Map<UUID, UUID> placedIn = s.getPutAways().stream().flatMap(p -> p.getItems().stream())
                .collect(Collectors.toMap(InboundPutAwayItem::getId, InboundPutAwayItem::getLocationId));
        UUID quarantine = s.getQuarantineLocationId();
        return new StaffShipmentResponse(s.getId(), s.getShipmentNumber(), s.getSellerId(), s.getWarehouseId(),
                warehouse == null ? null : warehouse.code(), warehouse == null ? null : warehouse.name(),
                quarantine, quarantine == null ? null : locationCodes.get(quarantine), s.getStatus(),
                s.getExpectedArrivalDate(), s.getShipTo(),
                s.getLines().stream().map(l -> Line.from(l, placedIn, locationCodes)).toList(),
                s.getPackages().stream().map(ShipmentResponse.Package::from).toList(), history(s, locationCodes),
                s.getPackagesReceivedCount(), s.getHasDiscrepancy(), s.getCreatedAt(), s.getSubmittedAt(),
                s.getReceivedAt(), s.getReceivedByUserId(), s.getInspectedAt(), s.getInspectedByUserId(),
                s.getCompletedAt(), s.getCompletedByUserId(), s.getCancelledAt(), s.getCancelledByUserId(),
                s.getCancelledFromStatus(), s.getCancelReason(), s.getCancelReasonCode(), s.getCancelNote(),
                s.getVersion());
    }

    /** UC-INBOUND-007: the items of a put away by line and location code, their barcodes ascending. */
    private static List<PutAway> history(InboundShipment s, Map<UUID, String> locationCodes) {
        Map<UUID, Integer> lineNumbers = s.getLines().stream()
                .collect(Collectors.toMap(InboundShipmentLine::getId, InboundShipmentLine::getLineNo));
        Map<UUID, List<String>> barcodes = s.getLines().stream().flatMap(l -> l.getUnits().stream())
                .filter(u -> u.getPutAwayItemId() != null)
                .collect(Collectors.groupingBy(InboundUnit::getPutAwayItemId,
                        Collectors.mapping(InboundUnit::getBarcode, Collectors.toList())));
        Comparator<PutAwayItem> order = Comparator.<PutAwayItem>comparingInt(i -> lineNumbers.get(i.lineId()))
                .thenComparing(PutAwayItem::locationCode, Comparator.nullsLast(Comparator.naturalOrder()));
        return s.getPutAways().stream().map(p -> new PutAway(p.getId(), p.getRecordedByUserId(), p.getRecordedAt(),
                p.getItems().stream()
                        .map(i -> new PutAwayItem(i.getLineId(), i.getLocationId(),
                                locationCodes.get(i.getLocationId()), i.getQuantity(),
                                barcodes.getOrDefault(i.getId(), List.of()).stream().sorted().toList()))
                        .sorted(order).toList())).toList();
    }
}
