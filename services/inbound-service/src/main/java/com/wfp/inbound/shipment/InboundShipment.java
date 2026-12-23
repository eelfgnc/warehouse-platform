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
import java.util.List;
import java.util.UUID;

/** Aggregate root: a shipment with its lines and packages. Columns of later steps are added with their use cases. */
@Entity
@Table(name = "inbound_shipment")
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

    @Column(name = "packages_received_count")
    private Integer packagesReceivedCount;

    @Column(name = "has_discrepancy")
    private Boolean hasDiscrepancy;

    @Column(name = "inspected_at")
    private Instant inspectedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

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

    protected InboundShipment() {
    }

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

    void cancelBySeller(String reason, UUID userId, Instant now) {
        cancelledFromStatus = status;
        status = ShipmentStatus.CANCELLED;
        cancelReason = reason;
        cancelledAt = now;
        cancelledByUserId = userId;
        updatedAt = now;
        updatedByUserId = userId;
    }

    public UUID getId() {
        return id;
    }

    public String getShipmentNumber() {
        return shipmentNumber;
    }

    public UUID getSellerId() {
        return sellerId;
    }

    public UUID getWarehouseId() {
        return warehouseId;
    }

    public ShipmentStatus getStatus() {
        return status;
    }

    public LocalDate getExpectedArrivalDate() {
        return expectedArrivalDate;
    }

    public ShipTo getShipTo() {
        return shipTo;
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }

    public Integer getPackagesReceivedCount() {
        return packagesReceivedCount;
    }

    public Boolean getHasDiscrepancy() {
        return hasDiscrepancy;
    }

    public Instant getInspectedAt() {
        return inspectedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }

    public ShipmentStatus getCancelledFromStatus() {
        return cancelledFromStatus;
    }

    public String getCancelReason() {
        return cancelReason;
    }

    public String getCancelReasonCode() {
        return cancelReasonCode;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    /** Null until the shipment is saved: Spring Data tells new rows apart by it. */
    public Long getVersion() {
        return version;
    }

    public List<InboundShipmentLine> getLines() {
        return Collections.unmodifiableList(lines);
    }

    public List<InboundPackage> getPackages() {
        return Collections.unmodifiableList(packages);
    }
}
