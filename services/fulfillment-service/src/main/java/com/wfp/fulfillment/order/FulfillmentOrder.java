package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.security.CurrentUser;
import com.wfp.fulfillment.common.util.Ids;
import com.wfp.fulfillment.order.dto.CancellationReasonCode;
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
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Aggregate root: an order with its recipient and lines. The columns of the later steps are mapped for the two views;
 * the use cases that write them add the behaviour.
 */
@Entity
@Table(name = "fulfillment_order")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FulfillmentOrder {

    /** Until picking has started (UC-FULFILLMENT-003 BR-2). */
    private static final Set<OrderStatus> SELLER_CANCELLABLE =
            Set.of(OrderStatus.AWAITING_RESERVATION, OrderStatus.ON_HOLD, OrderStatus.READY_FOR_PICKING);
    /**
     * Until the order is picked (BR-3, BR-4). That a manager cannot cancel an order without a warehouse is a matter
     * of which orders a manager sees.
     */
    private static final Set<OrderStatus> STAFF_CANCELLABLE = Set.of(OrderStatus.AWAITING_RESERVATION,
            OrderStatus.ON_HOLD, OrderStatus.READY_FOR_PICKING, OrderStatus.PICKING);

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

    /** Return-to-seller orders only. */
    @Column(name = "quarantine_lot_id", updatable = false)
    private UUID quarantineLotId;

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

    @Column(name = "picking_task_id")
    private UUID pickingTaskId;

    @Column(name = "picking_started_at")
    private Instant pickingStartedAt;

    @Column(name = "picking_started_by")
    private UUID pickingStartedBy;

    @Column(name = "picked_at")
    private Instant pickedAt;

    @Column(name = "picked_by")
    private UUID pickedBy;

    @Column(name = "parcel_weight_grams")
    private Integer parcelWeightGrams;

    @Column(name = "parcel_length_mm")
    private Integer parcelLengthMm;

    @Column(name = "parcel_width_mm")
    private Integer parcelWidthMm;

    @Column(name = "parcel_height_mm")
    private Integer parcelHeightMm;

    @Column(name = "packed_at")
    private Instant packedAt;

    @Column(name = "packed_by")
    private UUID packedBy;

    @Column(name = "shipped_at")
    private Instant shippedAt;

    @Column(name = "shipped_by")
    private UUID shippedBy;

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

    /** Staff only: never in the seller view or an event (TL-33). */
    @Column(name = "cancellation_note")
    private String cancellationNote;

    @Column(name = "cancelled_by")
    private UUID cancelledBy;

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

    /**
     * The return of a quarantine lot (UC-FULFILLMENT-007): ready for picking at once, without a reservation. A system
     * action, so it has no creator.
     */
    static FulfillmentOrder returnToSeller(String orderNumber, UUID sellerId, UUID quarantineLotId, UUID warehouseId,
                                           Recipient recipient, Instant now) {
        var order = new FulfillmentOrder();
        order.id = Ids.newId();
        order.orderNumber = orderNumber;
        order.sellerId = sellerId;
        order.type = OrderType.RETURN_TO_SELLER;
        order.status = OrderStatus.READY_FOR_PICKING;
        order.quarantineLotId = quarantineLotId;
        order.warehouseId = warehouseId;
        order.reservationAttempts = 1; // the column's minimum; never shown, as the order is never on hold
        order.readyForPickingAt = now;
        order.createdAt = now;
        order.updatedAt = now;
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

    /** UC-FULFILLMENT-008: a worker has started the picking task. A system action. */
    void startPicking(UUID taskId, UUID startedBy, Instant startedAt, Instant now) {
        require(OrderStatus.READY_FOR_PICKING);
        this.status = OrderStatus.PICKING;
        this.pickingTaskId = taskId;
        this.pickingStartedBy = startedBy;
        this.pickingStartedAt = startedAt;
        changed(null, now);
    }

    boolean pickable() {
        return status == OrderStatus.READY_FOR_PICKING || status == OrderStatus.PICKING;
    }

    /** UC-FULFILLMENT-010: the whole pick list was taken (BR-1). The task need not have been started (A1). */
    void pick(UUID userId, Instant now) {
        if (!pickable()) {
            throw new IllegalStateException("Order " + id + " cannot be picked in " + status);
        }
        this.status = OrderStatus.PICKED;
        this.pickedAt = now;
        this.pickedBy = userId;
        changed(userId, now);
    }

    /** UC-FULFILLMENT-011: the parcel is closed, weighed and measured. */
    void pack(int weightGrams, int lengthMm, int widthMm, int heightMm, UUID userId, Instant now) {
        require(OrderStatus.PICKED);
        this.status = OrderStatus.PACKED;
        this.parcelWeightGrams = weightGrams;
        this.parcelLengthMm = lengthMm;
        this.parcelWidthMm = widthMm;
        this.parcelHeightMm = heightMm;
        this.packedAt = now;
        this.packedBy = userId;
        changed(userId, now);
    }

    /** UC-FULFILLMENT-012: the parcel is handed to the carrier. SHIPPED is final (BR-4). */
    void ship(String carrier, String trackingNumber, UUID userId, Instant now) {
        require(OrderStatus.PACKED);
        this.status = OrderStatus.SHIPPED;
        this.carrier = carrier;
        this.trackingNumber = trackingNumber;
        this.shippedAt = now;
        this.shippedBy = userId;
        changed(userId, now);
    }

    /** Return-to-seller values are final: inventory-service has a copy of them on the quarantine lot (TL-29). */
    boolean trackingCorrectable() {
        return type == OrderType.STANDARD && status == OrderStatus.SHIPPED;
    }

    /** UC-FULFILLMENT-014: status, shipping time and shipping actor stay as they are (BR-1). */
    void correctTracking(String carrier, String trackingNumber, UUID userId, Instant now) {
        if (!trackingCorrectable()) {
            throw new IllegalStateException("The tracking of order " + id + " (" + type + ") cannot be corrected in "
                    + status);
        }
        this.carrier = carrier;
        this.trackingNumber = trackingNumber;
        changed(userId, now);
    }

    /** UC-FULFILLMENT-004: the next reservation attempt starts. */
    void retryReservation(UUID userId, Instant now) {
        require(OrderStatus.ON_HOLD);
        this.status = OrderStatus.AWAITING_RESERVATION;
        this.reservationAttempts++;
        clearHold();
        changed(userId, now);
    }

    /** Return-to-seller orders are never cancelled (BR-1). */
    boolean cancellableBySeller() {
        return type == OrderType.STANDARD && SELLER_CANCELLABLE.contains(status);
    }

    boolean cancellableByStaff() {
        return type == OrderType.STANDARD && STAFF_CANCELLABLE.contains(status);
    }

    /** UC-FULFILLMENT-003, seller path. */
    void cancelBySeller(String reason, UUID userId, String role, Instant now) {
        requireCancellable(cancellableBySeller());
        this.cancellationReason = reason;
        cancel(userId, role, now);
    }

    /** UC-FULFILLMENT-003, ops path. */
    void cancelByStaff(CancellationReasonCode reasonCode, String note, UUID userId, String role, Instant now) {
        requireCancellable(cancellableByStaff());
        this.cancellationReasonCode = reasonCode.name();
        this.cancellationNote = note;
        cancel(userId, role, now);
    }

    private void cancel(UUID userId, String role, Instant now) {
        this.cancelledFromStatus = status;
        this.status = OrderStatus.CANCELLED;
        this.cancelledAt = now;
        this.cancelledBy = userId;
        this.cancelledByRole = role;
        clearHold();
        changed(userId, now);
    }

    private void requireCancellable(boolean cancellable) {
        if (!cancellable) {
            throw new IllegalStateException("Order " + id + " (" + type + ") cannot be cancelled in " + status);
        }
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

    /** Staff see the orders of their warehouses, so none without a warehouse; admins see all (ADR-0017). */
    boolean visibleToStaff(CurrentUser user) {
        // the admin check is separate: an order without a warehouse is in nobody's scope
        return user.isAdmin() || warehouseId != null && user.warehouseScope().canAccess(warehouseId);
    }

    /** Null until the order is saved: Spring Data tells new rows apart by it. */
    public Long getVersion() {
        return version;
    }

    public List<FulfillmentOrderLine> getLines() {
        return Collections.unmodifiableList(lines);
    }
}
