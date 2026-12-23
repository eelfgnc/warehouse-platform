package com.wfp.warehouse.warehouse;

import com.wfp.warehouse.common.validation.NoNul;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** The shared {@code Address} value of events.md. Text is trimmed; a blank optional field counts as not sent. */
@Embeddable
public record Address(
        @Column(name = "address_line1", nullable = false) @NotBlank @Size(max = 200) @NoNul String line1,
        @Column(name = "address_line2") @Size(max = 200) @NoNul String line2,
        @Column(name = "address_city", nullable = false) @NotBlank @Size(max = 100) @NoNul String city,
        @Column(name = "address_postal_code") @Size(max = 20) @NoNul String postalCode,
        @Column(name = "address_region") @Size(max = 100) @NoNul String region,
        @Column(name = "address_country", nullable = false, length = 2) @JdbcTypeCode(SqlTypes.CHAR)
        @NotBlank @CountryCode String country) {

    public Address {
        line1 = Text.strip(line1);
        line2 = Text.stripToNull(line2);
        city = Text.strip(city);
        postalCode = Text.stripToNull(postalCode);
        region = Text.stripToNull(region);
    }
}
