package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.util.Ids;
import com.wfp.fulfillment.order.dto.Recipient;
import com.wfp.fulfillment.readmodel.ProductSummary;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Aggregate root: an order with its recipient and lines. The columns of the later steps are mapped as far as the seller
 * view reads them; the use cases that write them add the behaviour.
 */
@Entity
@Table(name = "fulfillment_order")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FulfillmentOrder {

    @Id
    private UUID id;

    @Column(name = "order_number", nullable = false, updatable = false)
    private String orderNumber;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_type", nullable = false, updatable = false)
    private OrderType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status;

    @Column(name = "external_order_reference")
    private String externalOrderReference;

    @Column(name = "sales_channel")
    private String salesChannel;

    @Column(name = "warehouse_id")
    private UUID warehouseId;

    @Column(name = "reservation_id")
    private UUID reservationId;

    @Column(name = "reservation_attempts", nullable = false)
    private int reservationAttempts;

    @Column(name = "hold_reason")
    private String holdReason;

    /** JSON array of {@link com.wfp.fulfillment.order.dto.HoldShortage}. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "hold_shortages")
    private String holdShortages;

    @Column(name = "held_at")
    private Instant heldAt;

    @Column(name = "ready_for_picking_at")
    private Instant readyForPickingAt;

    @Column(name = "picking_started_at")
    private Instant pickingStartedAt;

    @Column(name = "picked_at")
    private Instant pickedAt;

    @Column(name = "packed_at")
    private Instant packedAt;

    @Column(name = "shipped_at")
    private Instant shippedAt;

    private String carrier;

    @Column(name = "tracking_number")
    private String trackingNumber;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "cancelled_from_status")
    private OrderStatus cancelledFromStatus;

    @Column(name = "cancellation_reason")
    private String cancellationReason;

    @Column(name = "cancellation_reason_code")
    private String cancellationReasonCode;

    @Column(name = "cancelled_by_role")
    private String cancelledByRole;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Version
    private Long version;

    @OneToOne(mappedBy = "order", cascade = CascadeType.ALL, fetch = FetchType.LAZY, optional = false)
    private OrderRecipient recipient;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo")
    private List<FulfillmentOrderLine> lines = new ArrayList<>();

    /** A new standard order, waiting for the reservation (UC-FULFILLMENT-001). */
    static FulfillmentOrder standard(String orderNumber, UUID sellerId, String externalOrderReference,
                                     String salesChannel, Recipient recipient, UUID userId, Instant now) {
        var order = new FulfillmentOrder();
        order.id = Ids.newId();
        order.orderNumber = orderNumber;
        order.sellerId = sellerId;
        order.type = OrderType.STANDARD;
        order.status = OrderStatus.AWAITING_RESERVATION;
        order.externalOrderReference = externalOrderReference;
        order.salesChannel = salesChannel;
        order.reservationAttempts = 1;
        order.createdAt = now;
        order.createdBy = userId;
        order.updatedAt = now;
        order.updatedBy = userId;
        order.recipient = new OrderRecipient(order, recipient);
        return order;
    }

    /** UC-FULFILLMENT-005: inventory has reserved the stock and chosen the warehouse. A system action. */
    void readyForPicking(UUID warehouseId, UUID reservationId, Instant readyAt, Instant now) {
        require(OrderStatus.AWAITING_RESERVATION);
        this.status = OrderStatus.READY_FOR_PICKING;
        this.warehouseId = warehouseId;
        this.reservationId = reservationId;
        this.readyForPickingAt = readyAt;
        changed(null, now);
    }

    /** UC-FULFILLMENT-006: the reservation failed. A system action. */
    void putOnHold(String reason, String shortages, Instant failedAt, Instant now) {
        require(OrderStatus.AWAITING_RESERVATION);
        this.status = OrderStatus.ON_HOLD;
        this.holdReason = reason;
        this.holdShortages = shortages;
        this.heldAt = failedAt;
        changed(null, now);
    }

    /** UC-FULFILLMENT-004: the next reservation attempt starts. */
    void retryReservation(UUID userId, Instant now) {
        require(OrderStatus.ON_HOLD);
        this.status = OrderStatus.AWAITING_RESERVATION;
        this.reservationAttempts++;
        clearHold();
        changed(userId, now);
    }

    /** The hold data exists exactly while the order is on hold, so whatever leaves ON_HOLD calls this. */
    private void clearHold() {
        this.holdReason = null;
        this.holdShortages = null;
        this.heldAt = null;
    }

    private void changed(UUID userId, Instant now) {
        this.updatedBy = userId;
        this.updatedAt = now;
    }

    private void require(OrderStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("Order " + id + " is " + status + ", not " + expected);
        }
    }

    void addLine(ProductSummary product, int quantity) {
        lines.add(new FulfillmentOrderLine(this, lines.size() + 1, product, quantity));
    }

    /** Null until the order is saved: Spring Data tells new rows apart by it. */
    public Long getVersion() {
        return version;
    }

    public List<FulfillmentOrderLine> getLines() {
        return Collections.unmodifiableList(lines);
    }
}
