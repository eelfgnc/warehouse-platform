package com.wfp.inbound.shipment;

import com.wfp.inbound.common.util.Ids;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;

/** One (partial) put away, the {@code putAwayId} of the event. Append-only: never changed or deleted. */
@Entity
@Table(name = "inbound_put_away")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InboundPutAway {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shipment_id", nullable = false, updatable = false)
    private InboundShipment shipment;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @Column(name = "warehouse_id", nullable = false, updatable = false)
    private UUID warehouseId;

    @Column(name = "recorded_by_user_id", nullable = false, updatable = false)
    private UUID recordedByUserId;

    @Column(name = "recorded_at", nullable = false, updatable = false)
    private Instant recordedAt;

    @OneToMany(mappedBy = "putAway", cascade = CascadeType.PERSIST)
    @BatchSize(size = 100)
    private List<InboundPutAwayItem> items = new ArrayList<>();

    InboundPutAway(InboundShipment shipment, UUID userId, Instant now) {
        this.id = Ids.newId();
        this.shipment = shipment;
        this.sellerId = shipment.getSellerId();
        this.warehouseId = shipment.getWarehouseId();
        this.recordedByUserId = userId;
        this.recordedAt = now;
    }

    InboundPutAwayItem add(InboundShipmentLine line, UUID locationId, int quantity) {
        var item = new InboundPutAwayItem(this, line, locationId, quantity);
        items.add(item);
        return item;
    }

    public List<InboundPutAwayItem> getItems() {
        return Collections.unmodifiableList(items);
    }
}
