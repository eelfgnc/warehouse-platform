package com.wfp.inbound.shipment;

import com.wfp.inbound.common.util.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** One inspected unit of a serialized product; its ID and barcode are its identity in inventory too. */
@Entity
@Table(name = "inbound_unit")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InboundUnit {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "line_id", nullable = false, updatable = false)
    private InboundShipmentLine line;

    @Column(name = "shipment_id", nullable = false, updatable = false)
    private UUID shipmentId;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @Column(name = "product_id", nullable = false, updatable = false)
    private UUID productId;

    /** 0-based position in the inspection request (TL-31). */
    @Column(name = "unit_index", nullable = false, updatable = false)
    private int unitIndex;

    @Column(nullable = false, updatable = false)
    private String barcode;

    @Column(name = "manufacturer_serial", updatable = false)
    private String manufacturerSerial;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private UnitOutcome outcome;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason_code", updatable = false)
    private RejectionReason reasonCode;

    /** Null until the unit is put away; set once. */
    @Column(name = "put_away_item_id")
    private UUID putAwayItemId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    InboundUnit(InboundShipmentLine line, int unitIndex, String barcode, InspectionResult.Unit unit, Instant now) {
        this.id = Ids.newId();
        this.line = line;
        this.shipmentId = line.getShipment().getId();
        this.sellerId = line.getSellerId();
        this.productId = line.getProductId();
        this.unitIndex = unitIndex;
        this.barcode = barcode;
        this.manufacturerSerial = unit.manufacturerSerial();
        this.outcome = unit.outcome();
        this.reasonCode = unit.reasonCode();
        this.createdAt = now;
        this.updatedAt = now;
    }

    void place(UUID itemId, Instant now) {
        putAwayItemId = itemId;
        updatedAt = now;
    }
}
