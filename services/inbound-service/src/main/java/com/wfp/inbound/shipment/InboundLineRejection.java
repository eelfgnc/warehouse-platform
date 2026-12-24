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

/** How many units of a line were rejected for one reason. */
@Entity
@Table(name = "inbound_line_rejection")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InboundLineRejection {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "line_id", nullable = false, updatable = false)
    private InboundShipmentLine line;

    @Column(name = "shipment_id", nullable = false, updatable = false)
    private UUID shipmentId;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason_code", nullable = false, updatable = false)
    private RejectionReason reasonCode;

    @Column(nullable = false, updatable = false)
    private int quantity;

    @Column(updatable = false)
    private String note;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    InboundLineRejection(InboundShipmentLine line, InspectionResult.Rejection rejection, Instant now) {
        this.id = Ids.newId();
        this.line = line;
        this.shipmentId = line.getShipment().getId();
        this.sellerId = line.getSellerId();
        this.reasonCode = rejection.reasonCode();
        this.quantity = rejection.quantity();
        this.note = rejection.note();
        this.createdAt = now;
    }
}
