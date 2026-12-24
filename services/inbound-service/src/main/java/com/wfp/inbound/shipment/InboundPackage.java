package com.wfp.inbound.shipment;

import com.wfp.inbound.common.util.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "inbound_package")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InboundPackage {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shipment_id", nullable = false, updatable = false)
    private InboundShipment shipment;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @Column(name = "package_no", nullable = false, updatable = false)
    private short packageNo;

    private String carrier;

    @Column(name = "tracking_number")
    private String trackingNumber;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "receipt_flags", nullable = false)
    private String[] receiptFlags = {};

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    InboundPackage(InboundShipment shipment, int packageNo, String carrier, String trackingNumber, Instant now) {
        this.id = Ids.newId();
        this.shipment = shipment;
        this.sellerId = shipment.getSellerId();
        this.packageNo = (short) packageNo;
        this.carrier = carrier;
        this.trackingNumber = trackingNumber;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void flag(List<PackageFlag> flags, Instant now) {
        receiptFlags = flags.stream().map(PackageFlag::name).toArray(String[]::new);
        updatedAt = now;
    }

    public List<String> getReceiptFlags() {
        return List.of(receiptFlags);
    }

    /** The column is a smallint; callers work with {@code int}. */
    public int getPackageNo() {
        return packageNo;
    }
}
