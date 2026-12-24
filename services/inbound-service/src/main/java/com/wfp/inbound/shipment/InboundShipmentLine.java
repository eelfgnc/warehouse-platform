package com.wfp.inbound.shipment;

import com.wfp.inbound.common.util.Ids;
import com.wfp.inbound.readmodel.ReadModels;
import com.wfp.inbound.readmodel.TrackingMode;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;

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

    @OneToMany(mappedBy = "line", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("reasonCode")
    @BatchSize(size = 100)
    private List<InboundLineRejection> rejections = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "inbound_line_attachment", joinColumns = @JoinColumn(name = "line_id"))
    @OrderBy("attachmentId")
    @BatchSize(size = 100)
    @Getter(AccessLevel.NONE)
    private List<LineAttachment> attachments = new ArrayList<>();

    @OneToMany(mappedBy = "line", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("unitIndex")
    @BatchSize(size = 100)
    private List<InboundUnit> units = new ArrayList<>();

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

    /** @param barcodes one for every unit of the result, taken in order */
    void inspect(InspectionResult result, Iterator<String> barcodes, Instant now) {
        acceptedQuantity = result.accepted();
        rejectedQuantity = result.rejected();
        result.rejections().forEach(r -> rejections.add(new InboundLineRejection(this, r, now)));
        result.attachmentIds().forEach(id -> attachments.add(new LineAttachment(id, shipment.getId(), sellerId, now)));
        for (int i = 0; i < result.units().size(); i++) {
            units.add(new InboundUnit(this, i, barcodes.next(), result.units().get(i), now));
        }
        updatedAt = now;
    }

    void place(int quantity, Instant now) {
        putAwayQuantity += quantity;
        updatedAt = now;
    }

    public List<InboundLineRejection> getRejections() {
        return Collections.unmodifiableList(rejections);
    }

    public List<UUID> getAttachmentIds() {
        return attachments.stream().map(LineAttachment::attachmentId).toList();
    }

    public List<InboundUnit> getUnits() {
        return Collections.unmodifiableList(units);
    }

    /** The column is a smallint; callers work with {@code int}. */
    public int getLineNo() {
        return lineNo;
    }
}
