package com.wfp.inbound.shipment;

import com.wfp.inbound.common.util.Ids;
import com.wfp.inbound.readmodel.ReadModels;
import com.wfp.inbound.readmodel.TrackingMode;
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

@Entity
@Table(name = "inbound_shipment_line")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InboundShipmentLine {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shipment_id", nullable = false, updatable = false)
    private InboundShipment shipment;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @Column(name = "line_no", nullable = false, updatable = false)
    private short lineNo;

    @Column(name = "product_id", nullable = false, updatable = false)
    private UUID productId;

    @Column(nullable = false)
    private String sku;

    @Column(name = "product_name", nullable = false)
    private String productName;

    @Enumerated(EnumType.STRING)
    @Column(name = "tracking_mode", nullable = false)
    private TrackingMode trackingMode;

    @Column(name = "expected_quantity", nullable = false)
    private int expectedQuantity;

    @Column(name = "received_quantity")
    private Integer receivedQuantity;

    @Column(name = "accepted_quantity")
    private Integer acceptedQuantity;

    @Column(name = "rejected_quantity")
    private Integer rejectedQuantity;

    @Column(name = "put_away_quantity", nullable = false)
    private int putAwayQuantity;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    InboundShipmentLine(InboundShipment shipment, int lineNo, ReadModels.Product product, int expectedQuantity,
                        Instant now) {
        this.id = Ids.newId();
        this.shipment = shipment;
        this.sellerId = shipment.getSellerId();
        this.lineNo = (short) lineNo;
        this.productId = product.id();
        this.expectedQuantity = expectedQuantity;
        this.createdAt = now;
        refresh(product, now);
    }

    /** Takes over the current product data; the last time at submit, which is binding from then on (UC-INBOUND-003 BR-4). */
    final void refresh(ReadModels.Product product, Instant now) {
        sku = product.sku();
        productName = product.name();
        trackingMode = product.trackingMode();
        updatedAt = now;
    }

    void receive(int quantity, Instant now) {
        receivedQuantity = quantity;
        updatedAt = now;
    }

    /** The column is a smallint; callers work with {@code int}. */
    public int getLineNo() {
        return lineNo;
    }
}
