package com.wfp.inbound.shipment;

import com.wfp.inbound.common.util.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** What one put away placed of one line in one location. Append-only. */
@Entity
@Table(name = "inbound_put_away_item")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InboundPutAwayItem {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "put_away_id", nullable = false, updatable = false)
    private InboundPutAway putAway;

    @Column(name = "shipment_id", nullable = false, updatable = false)
    private UUID shipmentId;

    @Column(name = "line_id", nullable = false, updatable = false)
    private UUID lineId;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @Column(name = "product_id", nullable = false, updatable = false)
    private UUID productId;

    @Column(name = "location_id", nullable = false, updatable = false)
    private UUID locationId;

    @Column(nullable = false, updatable = false)
    private int quantity;

    InboundPutAwayItem(InboundPutAway putAway, InboundShipmentLine line, UUID locationId, int quantity) {
        this.id = Ids.newId();
        this.putAway = putAway;
        this.shipmentId = line.getShipment().getId();
        this.lineId = line.getId();
        this.sellerId = line.getSellerId();
        this.productId = line.getProductId();
        this.locationId = locationId;
        this.quantity = quantity;
    }
}
