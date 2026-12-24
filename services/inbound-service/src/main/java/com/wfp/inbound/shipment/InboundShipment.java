package com.wfp.inbound.shipment;

import com.wfp.inbound.common.util.Ids;
import com.wfp.inbound.readmodel.ReadModels;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Aggregate root: a shipment with its lines and packages. Columns of later steps are added with their use cases. */
@Entity
@Table(name = "inbound_shipment")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InboundShipment {

    @Id
    private UUID id;

    @Column(name = "shipment_number", nullable = false, updatable = false)
    private String shipmentNumber;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @Column(name = "warehouse_id", nullable = false)
    private UUID warehouseId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ShipmentStatus status;

    @Column(name = "expected_arrival_date")
    private LocalDate expectedArrivalDate;

    @Embedded
    private ShipTo shipTo;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "submitted_by_user_id")
    private UUID submittedByUserId;

    @Column(name = "received_at")
    private Instant receivedAt;

    @Column(name = "received_by_user_id")
    private UUID receivedByUserId;

    @Column(name = "packages_received_count")
    private Integer packagesReceivedCount;

    @Column(name = "has_discrepancy")
    private Boolean hasDiscrepancy;

    @Column(name = "inspected_at")
    private Instant inspectedAt;

    @Column(name = "inspected_by_user_id")
    private UUID inspectedByUserId;

    @Column(name = "quarantine_location_id")
    private UUID quarantineLocationId;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "completed_by_user_id")
    private UUID completedByUserId;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancelled_by_user_id")
    private UUID cancelledByUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "cancelled_from_status")
    private ShipmentStatus cancelledFromStatus;

    @Column(name = "cancel_reason")
    private String cancelReason;

    @Column(name = "cancel_reason_code")
    private String cancelReasonCode;

    /** Staff only: never part of a seller view or an event (TL-33). */
    @Column(name = "cancel_note")
    private String cancelNote;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by_user_id", nullable = false, updatable = false)
    private UUID createdByUserId;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by_user_id", nullable = false)
    private UUID updatedByUserId;

    @Version
    private Long version;

    @OneToMany(mappedBy = "shipment", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo")
    private List<InboundShipmentLine> lines = new ArrayList<>();

    @OneToMany(mappedBy = "shipment", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("packageNo")
    private List<InboundPackage> packages = new ArrayList<>();

    @OneToMany(mappedBy = "shipment", cascade = CascadeType.PERSIST)
    @OrderBy("recordedAt, id")
    private List<InboundPutAway> putAways = new ArrayList<>();

    InboundShipment(String shipmentNumber, UUID sellerId, ReadModels.Warehouse warehouse, LocalDate expectedArrivalDate,
                    UUID userId, Instant now) {
        this.id = Ids.newId();
        this.shipmentNumber = shipmentNumber;
        this.sellerId = sellerId;
        this.warehouseId = warehouse.id();
        this.shipTo = ShipTo.of(warehouse.address());
        this.status = ShipmentStatus.DRAFT;
        this.expectedArrivalDate = expectedArrivalDate;
        this.createdAt = now;
        this.createdByUserId = userId;
        this.updatedAt = now;
        this.updatedByUserId = userId;
    }

    void addLine(ReadModels.Product product, int expectedQuantity, Instant now) {
        lines.add(new InboundShipmentLine(this, lines.size() + 1, product, expectedQuantity, now));
    }

    void addPackage(String carrier, String trackingNumber, Instant now) {
        packages.add(new InboundPackage(this, packages.size() + 1, carrier, trackingNumber, now));
    }

    void removeContent() {
        lines.clear();
        packages.clear();
    }

    void edit(ShipTo address, LocalDate newExpectedArrivalDate, UUID userId, Instant now) {
        shipTo = address;
        expectedArrivalDate = newExpectedArrivalDate;
        // always a new value: Hibernate raises the version only if a column of this row changes
        updatedAt = now.isAfter(updatedAt) ? now : updatedAt.plusMillis(1);
        updatedByUserId = userId;
    }

    /** Freezes the content. The caller has checked it and has refreshed the lines. */
    void submit(ReadModels.Warehouse warehouse, UUID userId, Instant now) {
        status = ShipmentStatus.SUBMITTED;
        warehouseId = warehouse.id();
        shipTo = ShipTo.of(warehouse.address());
        submittedAt = now;
        submittedByUserId = userId;
        updatedAt = now;
        updatedByUserId = userId;
    }

    /**
     * UC-INBOUND-008: the real count of every line. Only a quantity that differs from the expected one is a
     * discrepancy; the number of packages and their flags are informational (BR-3).
     *
     * @param quantities by line ID, one for every line
     * @param flags      by package ID, only for flagged packages
     */
    void receive(Map<UUID, Integer> quantities, Map<UUID, List<PackageFlag>> flags, int packageCount, UUID userId,
                 Instant now) {
        lines.forEach(l -> l.receive(quantities.get(l.getId()), now));
        packages.stream().filter(p -> flags.containsKey(p.getId()))
                .forEach(p -> p.flag(flags.get(p.getId()), now));
        status = ShipmentStatus.RECEIVED;
        packagesReceivedCount = packageCount;
        hasDiscrepancy = lines.stream().anyMatch(l -> l.getReceivedQuantity() != l.getExpectedQuantity());
        receivedAt = now;
        receivedByUserId = userId;
        updatedAt = now;
        updatedByUserId = userId;
    }

    /**
     * UC-INBOUND-009. Without anything accepted there is nothing to put away, so the shipment is completed here.
     *
     * @param results            by line ID, one for every line
     * @param barcodes           one for every unit of the results, used in the order of the lines
     * @param quarantineLocation null if nothing is rejected
     */
    void inspect(Map<UUID, InspectionResult> results, Iterator<String> barcodes, UUID quarantineLocation,
                 UUID userId, Instant now) {
        lines.forEach(l -> l.inspect(results.get(l.getId()), barcodes, now));
        quarantineLocationId = quarantineLocation;
        inspectedAt = now;
        inspectedByUserId = userId;
        if (results.values().stream().anyMatch(r -> r.accepted() > 0)) {
            status = ShipmentStatus.INSPECTED;
        } else {
            status = ShipmentStatus.COMPLETED;
            completedAt = now;
            completedByUserId = userId;
        }
        updatedAt = now;
        updatedByUserId = userId;
    }

    /**
     * UC-INBOUND-010. The caller has checked the placements. Once everything accepted is placed, the shipment is
     * completed by this caller (BR-6).
     */
    InboundPutAway putAway(List<PutAwayPlacement> placements, UUID userId, Instant now) {
        var putAway = new InboundPutAway(this, userId, now);
        for (PutAwayPlacement placement : placements) {
            InboundPutAwayItem item = putAway.add(placement.line(), placement.locationId(), placement.quantity());
            placement.line().place(placement.quantity(), now);
            placement.units().forEach(u -> u.place(item.getId(), now));
        }
        putAways.add(putAway);
        if (lines.stream().allMatch(l -> l.getPutAwayQuantity() == l.getAcceptedQuantity())) {
            status = ShipmentStatus.COMPLETED;
            completedAt = now;
            completedByUserId = userId;
        }
        // always a new value: the version must rise, also when only child rows change
        updatedAt = now.isAfter(updatedAt) ? now : updatedAt.plusMillis(1);
        updatedByUserId = userId;
        return putAway;
    }

    void cancelBySeller(String reason, UUID userId, Instant now) {
        cancel(userId, now);
        cancelReason = reason;
    }

    /** UC-INBOUND-005: the seller sees the code, the note stays with the staff. */
    void cancelByStaff(CancelReasonCode reasonCode, String note, UUID userId, Instant now) {
        cancel(userId, now);
        cancelReasonCode = reasonCode.name();
        cancelNote = note;
    }

    /** Staff see a shipment only once it has been submitted, so also not a cancelled draft (PO-8). */
    boolean isVisibleToStaff() {
        return submittedAt != null;
    }

    private void cancel(UUID userId, Instant now) {
        cancelledFromStatus = status;
        status = ShipmentStatus.CANCELLED;
        cancelledAt = now;
        cancelledByUserId = userId;
        updatedAt = now;
        updatedByUserId = userId;
    }

    /** Null until the shipment is saved: Spring Data tells new rows apart by it. */
    public Long getVersion() {
        return version;
    }

    public List<InboundShipmentLine> getLines() {
        return Collections.unmodifiableList(lines);
    }

    public List<InboundPutAway> getPutAways() {
        return Collections.unmodifiableList(putAways);
    }

    public List<InboundPackage> getPackages() {
        return Collections.unmodifiableList(packages);
    }
}
