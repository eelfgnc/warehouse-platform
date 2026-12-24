package com.wfp.fulfillment.order;

import com.wfp.fulfillment.order.dto.Recipient;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Buyer personal data: never log it (BR-12). */
@Entity
@Table(name = "fulfillment_order_recipient")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderRecipient {

    @Id
    private UUID orderId;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id")
    private FulfillmentOrder order;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    private String name;
    private String phone;
    private String email;

    @Column(name = "address_line1")
    private String line1;

    @Column(name = "address_line2")
    private String line2;

    private String city;

    @Column(name = "postal_code")
    private String postalCode;

    private String region;

    @JdbcTypeCode(SqlTypes.CHAR)
    private String country;

    OrderRecipient(FulfillmentOrder order, Recipient recipient) {
        this.order = order;
        this.sellerId = order.getSellerId();
        this.name = recipient.name();
        this.phone = recipient.phone();
        this.email = recipient.email();
        this.line1 = recipient.address().line1();
        this.line2 = recipient.address().line2();
        this.city = recipient.address().city();
        this.postalCode = recipient.address().postalCode();
        this.region = recipient.address().region();
        this.country = recipient.address().country();
    }
}
