package com.wfp.inbound.shipment;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.wfp.inbound.readmodel.ReadModels;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Where the seller sends the packages: a copy of the warehouse address, the only warehouse data a seller sees. */
@Embeddable
public record ShipTo(
        @Column(name = "ship_to_line1", nullable = false) @Schema(requiredMode = REQUIRED) String line1,
        @Column(name = "ship_to_line2") String line2,
        @Column(name = "ship_to_city", nullable = false) @Schema(requiredMode = REQUIRED) String city,
        @Column(name = "ship_to_postal_code") String postalCode,
        @Column(name = "ship_to_region") String region,
        @Column(name = "ship_to_country", nullable = false, length = 2) @JdbcTypeCode(SqlTypes.CHAR)
        @Schema(requiredMode = REQUIRED) String country) {

    static ShipTo of(ReadModels.Address a) {
        return new ShipTo(a.line1(), a.line2(), a.city(), a.postalCode(), a.region(), a.country());
    }
}
