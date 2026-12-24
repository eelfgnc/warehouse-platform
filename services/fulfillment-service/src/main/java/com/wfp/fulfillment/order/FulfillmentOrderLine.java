package com.wfp.fulfillment.order;

import com.wfp.fulfillment.common.util.Ids;
import com.wfp.fulfillment.readmodel.ProductSummary;
import com.wfp.fulfillment.readmodel.TrackingMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Immutable, with the product as it was when the order was made (BR-11). */
@Entity
@Table(name = "fulfillment_order_line")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FulfillmentOrderLine {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    private FulfillmentOrder order;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @JdbcTypeCode(SqlTypes.SMALLINT)
    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "product_id", nullable = false, updatable = false)
    private UUID productId;

    @Column(nullable = false, updatable = false)
    private String sku;

    @Column(name = "product_name", nullable = false, updatable = false)
    private String productName;

    @Enumerated(EnumType.STRING)
    @Column(name = "tracking_mode", nullable = false, updatable = false)
    private TrackingMode trackingMode;

    @Column(nullable = false, updatable = false)
    private int quantity;

    FulfillmentOrderLine(FulfillmentOrder order, int lineNo, ProductSummary product, int quantity) {
        this.id = Ids.newId();
        this.order = order;
        this.sellerId = order.getSellerId();
        this.lineNo = lineNo;
        this.productId = product.productId();
        this.sku = product.sku();
        this.productName = product.name();
        this.trackingMode = product.trackingMode();
        this.quantity = quantity;
    }
}
